/*
 * Walks build-output directories and jars and enumerates ClassFileSources, applying the
 * configured include/exclude patterns and the traceLib policy (whether third-party jars are
 * analyzed at all).
 */
package org.hyrts.next.core.diff;

import org.hyrts.next.core.config.ClassPatternFilter;
import org.hyrts.next.core.config.HyRtsConfig;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class ClasspathScanner {

    /**
     * Enumerates every {@code .class} file under {@code root} with no scope filtering. If
     * {@code root} is a regular {@code .jar} file it is read as a jar; otherwise it is walked as a
     * directory tree. In both cases {@code module-info.class} and multi-release
     * {@code META-INF/versions/} entries are skipped.
     */
    public List<ClassFileSource> scan(Path root) throws IOException {
        if (isJar(root)) {
            return scanJar(root);
        }
        return scanDirectory(root);
    }

    /** Like {@link #scan(Path)} but applies {@code config}'s scope rules */
    public List<ClassFileSource> scan(Path root, HyRtsConfig config) throws IOException {
        if (config == null) {
            return scan(root);
        }
        if (isJar(root) && !config.traceLib()) {
            return new ArrayList<>();
        }
        ClassPatternFilter filter = ClassPatternFilter.from(config);
        List<ClassFileSource> result = new ArrayList<>();
        for (ClassFileSource source : scan(root)) {
            if (filter.isIncluded(source.className())) {
                result.add(source);
            }
        }
        return result;
    }

    private static boolean isJar(Path root) {
        return Files.isRegularFile(root)
                && root.getFileName().toString().toLowerCase().endsWith(".jar");
    }

    private List<ClassFileSource> scanDirectory(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".class"))
                    .filter(p -> !p.getFileName().toString().equals("module-info.class"))
                    .filter(p -> !p.toString().replace('\\', '/').contains("META-INF/versions/"))
                    .map(p -> (ClassFileSource) new DirClassFileSource(root, p))
                    .collect(Collectors.toList());
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private List<ClassFileSource> scanJar(Path jar) throws IOException {
        List<ClassFileSource> result = new ArrayList<>();
        try (JarFile jarFile = new JarFile(jar.toFile())) {
            Enumeration<JarEntry> entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                if (!name.endsWith(".class")) {
                    continue;
                }
                if (name.equals("module-info.class") || name.endsWith("/module-info.class")) {
                    continue;
                }
                if (name.startsWith("META-INF/versions/")) {
                    continue;
                }
                result.add(new JarClassFileSource(name, readEntry(jarFile, entry)));
            }
        }
        return result;
    }

    private static byte[] readEntry(JarFile jarFile, JarEntry entry) throws IOException {
        try (InputStream in = jarFile.getInputStream(entry)) {
            long size = entry.getSize();
            java.io.ByteArrayOutputStream out = size > 0
                    ? new java.io.ByteArrayOutputStream((int) Math.min(size, Integer.MAX_VALUE))
                    : new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static final class DirClassFileSource implements ClassFileSource {
        private final Path root;
        private final Path file;

        DirClassFileSource(Path root, Path file) {
            this.root = root;
            this.file = file;
        }

        @Override
        public String className() {
            String relative = root.relativize(file).toString().replace('\\', '/');
            return relative.substring(0, relative.length() - ".class".length()).replace('/', '.');
        }

        @Override
        public byte[] bytes() throws IOException {
            return Files.readAllBytes(file);
        }
    }

    private static final class JarClassFileSource implements ClassFileSource {
        private final String entryName;
        private final byte[] bytes;

        JarClassFileSource(String entryName, byte[] bytes) {
            this.entryName = entryName;
            this.bytes = bytes;
        }

        @Override
        public String className() {
            return entryName.substring(0, entryName.length() - ".class".length()).replace('/', '.');
        }

        @Override
        public byte[] bytes() {
            return bytes;
        }
    }
}
