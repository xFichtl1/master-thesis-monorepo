package org.hyrts.next.core.store;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.model.BlockKey;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.model.TestCoverage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileCoverageStoreTest {

    @Test
    void removeObsoleteDeletesCoverageForTestsNotInKnownSet(@TempDir Path buildOutputDir) throws IOException {
        StateDirectory stateDirectory = new StateDirectory(buildOutputDir);
        FileCoverageStore store = new FileCoverageStore(stateDirectory);

        store.write(new TestCoverage("KeptTest", Collections.singleton("Kept"), Collections.emptySet()));
        store.write(new TestCoverage("DeletedTest", Collections.singleton("Deleted"), Collections.emptySet()));

        assertEquals(new HashSet<>(Arrays.asList("KeptTest", "DeletedTest")), store.loadAll().keySet());

        store.removeObsolete(Collections.singleton("KeptTest"));

        Map<String, TestCoverage> remaining = store.loadAll();
        assertTrue(remaining.containsKey("KeptTest"));
        assertFalse(remaining.containsKey("DeletedTest"));
    }

    @Test
    void collectionProvenanceSurvivesTheRoundTrip(@TempDir Path buildOutputDir) throws IOException {
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));
        Set<MethodKey> methods = Collections.singleton(new MethodKey("Sub", "m", "()V"));

        store.write(new TestCoverage("SubTest", Collections.singleton("Sub"), methods,
                CoverageLevel.METH, true));

        TestCoverage read = store.loadAll().get("SubTest");
        assertEquals(CoverageLevel.METH, read.collectedAt());
        assertTrue(read.traceRTInfo());
        assertEquals(methods, read.coveredMethods());
    }

    @Test
    void coveredBlocksSurviveTheRoundTrip(@TempDir Path buildOutputDir) throws IOException {
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));
        MethodKey method = new MethodKey("Foo", "branchy", "(I)Ljava/lang/String;");
        Set<BlockKey> blocks = new LinkedHashSet<>(
                Arrays.asList(new BlockKey(method, 0), new BlockKey(method, 3)));

        store.write(new TestCoverage("FooTest", Collections.singleton("Foo"),
                Collections.singleton(method), blocks, CoverageLevel.BLOCK, false));

        TestCoverage read = store.loadAll().get("FooTest");
        assertEquals(CoverageLevel.BLOCK, read.collectedAt());
        assertEquals(blocks, read.coveredBlocks());
    }

    @Test
    void aMethodLevelRecordReadsBackWithNoBlocks(@TempDir Path buildOutputDir) throws IOException {
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));

        store.write(new TestCoverage("FooTest", Collections.singleton("Foo"),
                Collections.singleton(new MethodKey("Foo", "m", "()V")), CoverageLevel.METH, false));

        TestCoverage read = store.loadAll().get("FooTest");
        assertTrue(read.coveredBlocks().isEmpty());
        assertEquals(CoverageLevel.METH, read.collectedAt());
    }

    @Test
    void aRecordWithoutReceiverTypesReadsBackAsSuch(@TempDir Path buildOutputDir) throws IOException {
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));

        store.write(new TestCoverage("PlainTest", Collections.singleton("Plain"), Collections.emptySet()));

        TestCoverage read = store.loadAll().get("PlainTest");
        assertFalse(read.traceRTInfo());
        assertEquals(CoverageLevel.CLASS, read.collectedAt());
    }

    @Test
    void pendingRecordsAreInvisibleUntilCommitted(@TempDir Path buildOutputDir) throws IOException {
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));

        store.writePending(new TestCoverage("AlphaTest", Collections.singleton("Alpha"), Collections.emptySet()));
        assertTrue(store.loadAll().isEmpty());

        assertEquals(1, store.commitPending());
        assertEquals(Collections.singleton("AlphaTest"), store.loadAll().keySet());
    }

    @Test
    void commitMergesPendingOverCommittedAndKeepsUnrerunRecords(@TempDir Path buildOutputDir) throws IOException {
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));
        store.write(new TestCoverage("AlphaTest", Collections.singleton("Old"), Collections.emptySet()));
        store.write(new TestCoverage("BetaTest", Collections.singleton("Beta"), Collections.emptySet()));

        // Only AlphaTest reran, producing a fresh pending record with different coverage
        store.writePending(new TestCoverage("AlphaTest", Collections.singleton("New"), Collections.emptySet()));
        assertEquals(1, store.commitPending());

        Map<String, TestCoverage> committed = store.loadAll();
        assertEquals(Collections.singleton("New"), committed.get("AlphaTest").coveredClasses());
        assertEquals(Collections.singleton("Beta"), committed.get("BetaTest").coveredClasses());
    }

    @Test
    void commitForgetsSelectedTestsThatDidNotRun(@TempDir Path buildOutputDir) throws IOException {
        StateDirectory stateDirectory = new StateDirectory(buildOutputDir);
        FileCoverageStore store = new FileCoverageStore(stateDirectory);
        store.write(new TestCoverage("RanTest", Collections.singleton("Old"), Collections.emptySet()));
        store.write(new TestCoverage("SkippedTest", Collections.singleton("Old"), Collections.emptySet()));
        store.write(new TestCoverage("ExcludedTest", Collections.singleton("Kept"), Collections.emptySet()));
        new ExcludesFileWriter().writePlainList(stateDirectory.pendingSelectedTestsFile(),
                new LinkedHashSet<>(Arrays.asList("RanTest", "SkippedTest")));
        store.writePending(new TestCoverage("RanTest", Collections.singleton("New"), Collections.emptySet()));

        assertEquals(1, store.commitPending());

        Map<String, TestCoverage> committed = store.loadAll();
        assertEquals(new LinkedHashSet<>(Arrays.asList("RanTest", "ExcludedTest")), committed.keySet());
        assertEquals(Collections.singleton("New"), committed.get("RanTest").coveredClasses());
    }

    @Test
    void commitPendingIsANoOpWhenNothingWasStaged(@TempDir Path buildOutputDir) throws IOException {
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));

        assertEquals(0, store.commitPending());
        assertTrue(store.loadAll().isEmpty());
    }

    @Test
    void discardDropsPendingWithoutTouchingCommitted(@TempDir Path buildOutputDir) throws IOException {
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));
        store.write(new TestCoverage("KeptTest", Collections.singleton("Kept"), Collections.emptySet()));
        store.writePending(new TestCoverage("StaleTest", Collections.singleton("Stale"), Collections.emptySet()));

        store.discardPending();

        assertEquals(0, store.commitPending());
        assertEquals(Collections.singleton("KeptTest"), store.loadAll().keySet());
    }

    @Test
    void recordsOfOneLoadShareTheirKeys(@TempDir Path buildOutputDir) throws IOException {
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));
        MethodKey shared = new MethodKey("Foo", "m", "()V");
        store.write(new TestCoverage("ATest", Collections.singleton("Foo"),
                new LinkedHashSet<>(Arrays.asList(shared, new MethodKey("Foo", "a", "()V")))));
        store.write(new TestCoverage("BTest", Collections.singleton("Foo"), Collections.singleton(shared)));

        Map<String, TestCoverage> loaded = store.loadAll();
        MethodKey fromA = loaded.get("ATest").coveredMethods().stream()
                .filter(shared::equals).findFirst().get();
        MethodKey fromB = loaded.get("BTest").coveredMethods().iterator().next();
        assertTrue(fromA == fromB, "one instance per distinct method within a load");
        assertTrue(loaded.get("BTest").coveredMethods().contains(new MethodKey("Foo", "m", "()V")));
        assertFalse(loaded.get("BTest").coveredMethods().contains(new MethodKey("Foo", "a", "()V")));
        assertFalse(loaded.get("BTest").coveredClasses().contains("Bar"));
        assertEquals(2, loaded.get("ATest").coveredMethods().size());
    }

    @Test
    void removeObsoleteIsANoOpWhenCoverageDirectoryDoesNotExistYet(@TempDir Path buildOutputDir) throws IOException {
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));

        store.removeObsolete(Collections.emptySet());

        assertTrue(store.loadAll().isEmpty());
    }
}
