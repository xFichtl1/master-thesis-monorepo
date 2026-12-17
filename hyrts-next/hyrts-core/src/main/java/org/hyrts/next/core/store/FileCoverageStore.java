/*
 * Default CoverageStore: one versioned binary file per test class under the state directory's
 * coverage subdir.
 */
package org.hyrts.next.core.store;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.model.BlockKey;
import org.hyrts.next.core.model.CompactSet;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.model.TestCoverage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

public class FileCoverageStore implements CoverageStore {

    private static final Logger log = LoggerFactory.getLogger(FileCoverageStore.class);
    private static final int MAGIC = 0x48525443; // "HRTC"
    private static final int FORMAT_VERSION = 4;

    private final StateDirectory stateDirectory;

    public FileCoverageStore(StateDirectory stateDirectory) {
        this.stateDirectory = stateDirectory;
    }

    @Override
    public Map<String, TestCoverage> loadAll() {
        Path dir = stateDirectory.coverageDir();
        Map<String, TestCoverage> result = new LinkedHashMap<>();
        if (!Files.isDirectory(dir)) {
            return result;
        }
        Tables tables = new Tables();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.bin")) {
            for (Path file : files) {
                TestCoverage coverage = readOne(file, tables);
                if (coverage != null) {
                    result.put(coverage.testClassName(), coverage);
                }
            }
        } catch (IOException e) {
            log.warn("failed to list coverage directory {}, treating as no coverage", dir, e);
            return new LinkedHashMap<>();
        }
        return result;
    }

    @Override
    public void write(TestCoverage coverage) throws IOException {
        writeInto(stateDirectory.coverageDir(), coverage);
    }

    @Override
    public void writePending(TestCoverage coverage) throws IOException {
        writeInto(stateDirectory.pendingCoverageDir(), coverage);
    }

    @Override
    public int commitPending() throws IOException {
        Path pending = stateDirectory.pendingCoverageDir();
        if (!Files.isDirectory(pending)) {
            return 0;
        }
        Path committed = stateDirectory.coverageDir();
        Files.createDirectories(committed);
        Path selectedList = stateDirectory.pendingSelectedTestsFile();
        if (Files.isRegularFile(selectedList)) {
            int forgotten = 0;
            for (String line : Files.readAllLines(selectedList, StandardCharsets.UTF_8)) {
                String testClassName = line.trim();
                String fileName = fileNameFor(testClassName);
                if (!testClassName.isEmpty() && !Files.exists(pending.resolve(fileName))
                        && Files.deleteIfExists(committed.resolve(fileName))) {
                    forgotten++;
                }
            }
            if (forgotten > 0) {
                log.info("forgot the coverage of {} selected test class(es) that did not run; they run "
                        + "as new tests next build", forgotten);
            }
        }
        int promoted = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(pending, "*.bin")) {
            for (Path file : files) {
                Files.move(file, committed.resolve(file.getFileName()),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                promoted++;
            }
        }
        deleteTree(pending);
        return promoted;
    }

    @Override
    public void discardPending() throws IOException {
        deleteTree(stateDirectory.pendingCoverageDir());
    }

    private static void writeInto(Path dir, TestCoverage coverage) throws IOException {
        Files.createDirectories(dir);
        Path target = dir.resolve(fileNameFor(coverage.testClassName()));
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        // Format:
        // 1. the header
        // 2. each distinct string once and every entry as indexes into that list
        Map<String, Integer> strings = new LinkedHashMap<>();
        for (String className : coverage.coveredClasses()) {
            index(strings, className);
        }
        for (MethodKey method : coverage.coveredMethods()) {
            index(strings, method);
        }
        for (BlockKey block : coverage.coveredBlocks()) {
            index(strings, block.method());
        }
        try (OutputStream fos = Files.newOutputStream(tmp);
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(fos))) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeUTF(coverage.testClassName());
            out.writeUTF(coverage.collectedAt().name());
            out.writeBoolean(coverage.traceRTInfo());
            out.writeInt(strings.size());
            for (String string : strings.keySet()) {
                out.writeUTF(string);
            }
            out.writeInt(coverage.coveredClasses().size());
            for (String className : coverage.coveredClasses()) {
                out.writeInt(strings.get(className));
            }
            out.writeInt(coverage.coveredMethods().size());
            for (MethodKey method : coverage.coveredMethods()) {
                writeMethod(out, strings, method);
            }
            out.writeInt(coverage.coveredBlocks().size());
            for (BlockKey block : coverage.coveredBlocks()) {
                writeMethod(out, strings, block.method());
                out.writeInt(block.blockId());
            }
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void index(Map<String, Integer> strings, String string) {
        if (!strings.containsKey(string)) {
            strings.put(string, strings.size());
        }
    }

    private static void index(Map<String, Integer> strings, MethodKey method) {
        index(strings, method.ownerClassName());
        index(strings, method.name());
        index(strings, method.descriptor());
    }

    private static void writeMethod(DataOutputStream out, Map<String, Integer> strings, MethodKey method)
            throws IOException {
        out.writeInt(strings.get(method.ownerClassName()));
        out.writeInt(strings.get(method.name()));
        out.writeInt(strings.get(method.descriptor()));
    }

    @Override
    public void removeObsolete(Set<String> knownTests) throws IOException {
        Path dir = stateDirectory.coverageDir();
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.bin")) {
            for (Path file : files) {
                String testClassName = readTestClassName(file);
                if (testClassName != null && !knownTests.contains(testClassName)) {
                    Files.deleteIfExists(file);
                }
            }
        }
    }

    public static TestCoverage read(Path file) {
        return readOne(file, new Tables());
    }

    /**
     * The tables one load shares between its records, so each distinct string, class and method
     * exists once and every record holds only int ids (CompactSet).
     */
    private static final class Tables {
        final CompactSet.Table<String> strings = new CompactSet.Table<>();
        final CompactSet.Table<String> classes = new CompactSet.Table<>();
        final CompactSet.Table<MethodKey> methods = new CompactSet.Table<>();
    }

    /** Reads magic, version and test class name. null if this is not a readable record. */
    private static String readTestClassName(Path file) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            return readHeader(in, file) ? in.readUTF() : null;
        } catch (IOException e) {
            log.warn("failed to read coverage file {}, skipping", file, e);
            return null;
        }
    }

    private static boolean readHeader(DataInputStream in, Path file) throws IOException {
        if (in.readInt() != MAGIC) {
            log.warn("coverage file {} has an unrecognized header, skipping", file);
            return false;
        }
        if (in.readInt() != FORMAT_VERSION) {
            log.warn("coverage file {} has an unsupported format version, skipping", file);
            return false;
        }
        return true;
    }

    private static TestCoverage readOne(Path file, Tables tables) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (!readHeader(in, file)) {
                return null;
            }
            String testClassName = in.readUTF();
            CoverageLevel collectedAt = parseLevel(in.readUTF(), file);
            boolean traceRTInfo = in.readBoolean();
            String[] strings = new String[in.readInt()];
            for (int i = 0; i < strings.length; i++) {
                strings[i] = tables.strings.canonical(in.readUTF());
            }
            int[] classes = new int[in.readInt()];
            for (int i = 0; i < classes.length; i++) {
                classes[i] = tables.classes.intern(strings[in.readInt()]);
            }
            int[] methods = new int[in.readInt()];
            for (int i = 0; i < methods.length; i++) {
                methods[i] = tables.methods.intern(readMethod(in, strings));
            }
            int blockCount = in.readInt();
            Set<BlockKey> blocks = new LinkedHashSet<>();
            for (int i = 0; i < blockCount; i++) {
                blocks.add(new BlockKey(tables.methods.canonical(readMethod(in, strings)), in.readInt()));
            }
            return new TestCoverage(testClassName, CompactSet.of(tables.classes, classes),
                    CompactSet.of(tables.methods, methods), blocks, collectedAt, traceRTInfo);
        } catch (IOException | RuntimeException e) {
            log.warn("failed to read coverage file {}, skipping", file, e);
            return null;
        }
    }

    private static MethodKey readMethod(DataInputStream in, String[] strings) throws IOException {
        return new MethodKey(strings[in.readInt()], strings[in.readInt()], strings[in.readInt()]);
    }

    private static CoverageLevel parseLevel(String name, Path file) {
        try {
            return CoverageLevel.valueOf(name);
        } catch (IllegalArgumentException e) {
            log.warn("coverage file {} names an unknown coverage level '{}', treating it as CLASS", file, name);
            return CoverageLevel.CLASS;
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static String fileNameFor(String testClassName) {
        return testClassName.replaceAll("[^A-Za-z0-9_.-]", "_") + ".bin";
    }
}
