package org.hyrts.next.agent.rt;

import org.hyrts.next.core.store.FailedTestStore;
import org.hyrts.next.core.store.StateDirectory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class FailedTestRecorderTest {

    @TempDir
    Path tempFolder;

    @AfterEach
    public void uninstall() {
        FailedTestRecorder.uninstall();
    }

    private FailedTestStore installStore() {
        FailedTestStore store = new FailedTestStore(new StateDirectory(tempFolder));
        FailedTestRecorder.install(store);
        return store;
    }

    @Test
    public void recordIsANoOpWhenNoStoreInstalled() {
        // Must not throw - developer running without -javaagent.
        FailedTestRecorder.record("SomeTest", false);
    }

    @Test
    public void failAddsAndPassRemovesTheTestClass() {
        FailedTestStore store = installStore();

        FailedTestRecorder.record("RedTest", false);
        assertTrue(store.load().contains("RedTest"), "a failed class becomes red");

        FailedTestRecorder.record("RedTest", true);
        assertFalse(store.load().contains("RedTest"), "the same class passing clears it");
    }

    @Test
    public void passingAClassThatWasNeverRedDoesNotCreateSpuriousEntries() {
        FailedTestStore store = installStore();

        FailedTestRecorder.record("GreenTest", true);

        assertTrue(store.load().isEmpty());
    }

    @Test
    public void redSetAccumulatesAcrossDistinctClassesAndClearsIndependently() {
        FailedTestStore store = installStore();

        FailedTestRecorder.record("RedA", false);
        FailedTestRecorder.record("RedB", false);
        assertEquals(2, store.load().size());

        FailedTestRecorder.record("RedA", true);
        assertFalse(store.load().contains("RedA"));
        assertTrue(store.load().contains("RedB"));
    }
}
