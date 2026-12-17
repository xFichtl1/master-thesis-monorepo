package org.hyrts.next.core.store;

import org.hyrts.next.core.checksum.ClassSummary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BinaryChecksumStoreTest {

    private static ClassSummary summary(String className, String contentHash) {
        return new ClassSummary(className, null, Collections.emptyList(), Collections.emptyList(), "header",
                contentHash, Collections.emptyMap());
    }

    @Test
    void stagePendingDoesNotAffectTheCommittedBaseline(@TempDir Path buildOutputDir) throws IOException {
        BinaryChecksumStore store = new BinaryChecksumStore(new StateDirectory(buildOutputDir));

        store.stagePending(Collections.singletonMap("Foo", summary("Foo", "hash-1")));

        assertEquals(Optional.empty(), store.load());
    }

    @Test
    void commitPendingPromotesTheStagedSnapshotAndClearsPending(@TempDir Path buildOutputDir) throws IOException {
        BinaryChecksumStore store = new BinaryChecksumStore(new StateDirectory(buildOutputDir));
        StateDirectory stateDirectory = new StateDirectory(buildOutputDir);

        store.stagePending(Collections.singletonMap("Foo", summary("Foo", "hash-1")));
        boolean committed = store.commitPending();

        assertTrue(committed);
        Map<String, ClassSummary> baseline = store.load().get();
        assertEquals("hash-1", baseline.get("Foo").contentHash());
        assertFalse(Files.exists(stateDirectory.pendingChecksumSnapshotFile()));
    }

    @Test
    void commitPendingIsANoOpWhenNothingWasStaged(@TempDir Path buildOutputDir) throws IOException {
        BinaryChecksumStore store = new BinaryChecksumStore(new StateDirectory(buildOutputDir));

        boolean committed = store.commitPending();

        assertFalse(committed);
        assertEquals(Optional.empty(), store.load());
    }

    @Test
    void discardPendingRemovesTheStagedSnapshotWithoutTouchingTheCommittedBaseline(@TempDir Path buildOutputDir)
            throws IOException {
        BinaryChecksumStore store = new BinaryChecksumStore(new StateDirectory(buildOutputDir));
        StateDirectory stateDirectory = new StateDirectory(buildOutputDir);

        store.save(Collections.singletonMap("Foo", summary("Foo", "hash-committed")));
        store.stagePending(Collections.singletonMap("Foo", summary("Foo", "hash-staged")));

        store.discardPending();

        assertFalse(Files.exists(stateDirectory.pendingChecksumSnapshotFile()));
        Map<String, ClassSummary> baseline = store.load().get();
        assertEquals("hash-committed", baseline.get("Foo").contentHash());
    }
}
