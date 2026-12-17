/*
 * Handles all of the INTERNAL on-disk state layout (checksum snapshot file, per-test coverage
 * subdirectory, PENDING area for the two-phase commit, the generated excludes file, the failed-
 * tests list) beneath a state directory.
 */
package org.hyrts.next.core.store;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

public class StateDirectory {

    private final Path stateDir;

    public StateDirectory(Path stateDir) {
        this.stateDir = stateDir;
    }

    public Path checksumSnapshotFile() {
        return stateDir.resolve("checksum.bin");
    }

    /** Snapshot staged by {@code select}. */
    public Path pendingChecksumSnapshotFile() {
        return stateDir.resolve("pending").resolve("checksum.bin");
    }

    public Path coverageDir() {
        return stateDir.resolve("coverage");
    }

    /** Coverage staged by the agent DURING the test run. */
    public Path pendingCoverageDir() {
        return stateDir.resolve("pending").resolve("coverage");
    }

    /** Written by the Gradle plugin when the Test task actually executes. */
    public Path testRunMarker() {
        return pendingCoverageDir().resolve("test-ran");
    }

    /**
     * The test classes {@code select} chose to run.
     */
    public Path pendingSelectedTestsFile() {
        return pendingCoverageDir().resolve("selected-tests.txt");
    }

    /** Surefire/Failsafe excludesFile rendered by ExcludesFileWriter. */
    public Path excludesFile() {
        return stateDir.resolve("excludes.txt");
    }

    /** Per-jar cache of the auxiliary inheritance skeletons {@code VersionDiffEngine.scanAuxiliary}. */
    public Path auxCacheDir() {
        return stateDir.resolve("aux-cache");
    }

    /** Test classes that ran but failed and must stay always-selected until they go green again. */
    public Path failedTestsFile() {
        return stateDir.resolve("failed-tests.txt");
    }

    /** Cross-process lock guarding read-modify-write of {@link #failedTestsFile()}. */
    public Path failedTestsLockFile() {
        return stateDir.resolve("failed-tests.lock");
    }

    /** Creates the state directory if absent. Callers must invoke this before writing into it. */
    public void ensureExists() throws IOException {
        Files.createDirectories(stateDir);
    }

    /**
     * Recursively deletes the whole state directory (committed baseline, pending area, coverage,
     * excludes file - everything under here), forcing a full retest-all with fresh coverage on
     * the next build.
     *
     * @return {@code true} if the state directory existed and was deleted. {@code false} if there
     *         was nothing to delete.
     */
    public boolean deleteAll() throws IOException {
        if (!Files.exists(stateDir)) {
            return false;
        }
        try (Stream<Path> walk = Files.walk(stateDir)) {
            try {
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
        return true;
    }
}
