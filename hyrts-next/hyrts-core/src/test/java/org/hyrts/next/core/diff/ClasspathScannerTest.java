package org.hyrts.next.core.diff;

import org.hyrts.next.core.config.HyRtsConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClasspathScannerTest {

    @Test
    void scansClassEntriesFromAJarSkippingModuleInfoAndMultiRelease(@TempDir Path dir)
            throws IOException {
        Path jar = dir.resolve("classes.jar");
        Map<String, byte[]> entries = new TreeMap<>();
        entries.put("com/example/Foo.class", new byte[] {1, 2, 3});
        entries.put("com/example/sub/Bar.class", new byte[] {4, 5});
        entries.put("module-info.class", new byte[] {6});
        entries.put("META-INF/versions/17/com/example/Foo.class", new byte[] {7});
        entries.put("com/example/notes.txt", new byte[] {8});
        writeJar(jar, entries);

        List<ClassFileSource> sources = new ClasspathScanner().scan(jar);

        Map<String, byte[]> byName = new TreeMap<>();
        for (ClassFileSource s : sources) {
            byName.put(s.className(), s.bytes());
        }

        assertEquals(2, byName.size());
        assertArrayEquals(new byte[] {1, 2, 3}, byName.get("com.example.Foo"));
        assertArrayEquals(new byte[] {4, 5}, byName.get("com.example.sub.Bar"));
    }

    @Test
    void stillWalksDirectoryTreesWhenRootIsNotAJar(@TempDir Path dir) throws IOException {
        Path pkg = Files.createDirectories(dir.resolve("com/example"));
        Files.write(pkg.resolve("Foo.class"), new byte[] {9});
        Files.write(pkg.resolve("module-info.class"), new byte[] {10});
        Files.write(pkg.resolve("Foo.txt"), new byte[] {11});

        List<ClassFileSource> sources = new ClasspathScanner().scan(dir);

        assertEquals(1, sources.size());
        assertEquals("com.example.Foo", sources.get(0).className());
        assertArrayEquals(new byte[] {9}, sources.get(0).bytes());
    }

    @Test
    void traceLibFalseSkipsJarRootsWholesale(@TempDir Path dir) throws IOException {
        Path jar = dir.resolve("lib.jar");
        writeJar(jar, Collections.singletonMap("com/example/Foo.class", new byte[] {1}));

        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(dir).traceLib(false).build();

        assertTrue(new ClasspathScanner().scan(jar, config).isEmpty());
    }

    @Test
    void traceLibTrueScansJarRoots(@TempDir Path dir) throws IOException {
        Path jar = dir.resolve("lib.jar");
        writeJar(jar, Collections.singletonMap("com/example/Foo.class", new byte[] {1}));

        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(dir).traceLib(true).build();

        List<ClassFileSource> sources = new ClasspathScanner().scan(jar, config);
        assertEquals(1, sources.size());
        assertEquals("com.example.Foo", sources.get(0).className());
    }

    @Test
    void includeExcludePatternsFilterDirectoryClasses(@TempDir Path dir) throws IOException {
        Path keepPkg = Files.createDirectories(dir.resolve("com/example/keep"));
        Path dropPkg = Files.createDirectories(dir.resolve("com/example/generated"));
        Files.write(keepPkg.resolve("Foo.class"), new byte[] {1});
        Files.write(dropPkg.resolve("Gen.class"), new byte[] {2});

        HyRtsConfig config = HyRtsConfig.builder()
                .stateDirectory(dir)
                .includePatterns(Collections.singletonList("com/example/**"))
                .excludePatterns(Collections.singletonList("com/example/generated/**"))
                .build();

        List<ClassFileSource> sources = new ClasspathScanner().scan(dir, config);
        assertEquals(1, sources.size());
        assertEquals("com.example.keep.Foo", sources.get(0).className());
    }

    @Test
    void nullConfigScansEverythingUnfiltered(@TempDir Path dir) throws IOException {
        Path jar = dir.resolve("lib.jar");
        writeJar(jar, Collections.singletonMap("com/example/Foo.class", new byte[] {1}));

        assertEquals(1, new ClasspathScanner().scan(jar, null).size());
    }

    private static void writeJar(Path jar, Map<String, byte[]> entries) throws IOException {
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                out.putNextEntry(new JarEntry(e.getKey()));
                out.write(e.getValue());
                out.closeEntry();
            }
        }
    }
}
