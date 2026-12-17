package org.hyrts.next.core.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StateDirectoryTest {

    @Test
    void deleteAllRemovesTheWholeStateDirectoryIncludingNestedFiles(@TempDir Path parent)
            throws IOException {
        Path stateDir = parent.resolve(".hyrts").resolve("unit");
        StateDirectory stateDirectory = new StateDirectory(stateDir);
        stateDirectory.ensureExists();
        Files.createDirectories(stateDirectory.coverageDir());
        Files.write(stateDirectory.checksumSnapshotFile(), new byte[] {1, 2, 3});
        Files.write(stateDirectory.coverageDir().resolve("SomeTest.bin"), new byte[] {4, 5, 6});
        Files.createDirectories(stateDirectory.pendingChecksumSnapshotFile().getParent());
        Files.write(stateDirectory.pendingChecksumSnapshotFile(), new byte[] {7, 8, 9});

        boolean deleted = stateDirectory.deleteAll();

        assertTrue(deleted);
        assertFalse(Files.exists(stateDir));
    }

    @Test
    void deleteAllIsANoOpWhenTheStateDirectoryDoesNotExist(@TempDir Path parent) throws IOException {
        Path stateDir = parent.resolve(".hyrts").resolve("unit");
        StateDirectory stateDirectory = new StateDirectory(stateDir);

        boolean deleted = stateDirectory.deleteAll();

        assertFalse(deleted);
        assertTrue(Files.exists(parent));
        assertFalse(Files.exists(stateDir));
    }
}
