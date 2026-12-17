package org.hyrts.next.agent.rt;

import org.hyrts.next.core.model.BlockKey;
import org.hyrts.next.core.model.MethodKey;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class InMemoryCoverageCollectorTest {

    private final InMemoryCoverageCollector collector = new InMemoryCoverageCollector();

    /** JVM/Surefire bootstrap and the first test class's own static init happen before any event. */
    @Test
    public void probesBeforeTheFirstTestClassGoToThatClass() {
        collector.classCovered("com.example.LoadedDuringBootstrap");

        collector.testClassStarted("com.example.FirstTest");
        collector.classCovered("com.example.Touched");

        Set<String> covered = collector.testClassFinished("com.example.FirstTest").classes();
        assertTrue(covered.contains("com.example.LoadedDuringBootstrap"), "bootstrap probe kept");
        assertTrue(covered.contains("com.example.Touched"));
    }

    /**
     * With real class boundaries, everything probed while a class is active:
     * static init, @BeforeClass, the tests, @AfterClass
     */
    @Test
    public void probesWhileAClassIsActiveBelongToThatClassOnly() {
        collector.testClassStarted("com.example.ATest");
        collector.classCovered("com.example.OnlyA");
        collector.classCovered("com.example.AlsoA");
        Set<String> a = collector.testClassFinished("com.example.ATest").classes();

        collector.testClassStarted("com.example.BTest");
        collector.classCovered("com.example.OnlyB");
        Set<String> b = collector.testClassFinished("com.example.BTest").classes();

        assertTrue(a.contains("com.example.OnlyA"));
        assertTrue(a.contains("com.example.AlsoA"), "@AfterClass-region coverage stays with its class");
        assertTrue(b.contains("com.example.OnlyB"));
        assertFalse(b.contains("com.example.OnlyA"), "B must not inherit A's own coverage");
        assertFalse(b.contains("com.example.AlsoA"));
    }

    @Test
    public void anUnattributedProbeReachesBothTheFinishingAndTheNextClass() throws Exception {
        collector.testClassStarted("com.example.ATest");
        collector.classCovered("com.example.OnlyA");
        Thread worker = new Thread(() -> collector.classCovered("com.example.Shared"));
        worker.start();
        worker.join();

        Set<String> a = collector.testClassFinished("com.example.ATest").classes();
        collector.testClassStarted("com.example.BTest");
        Set<String> b = collector.testClassFinished("com.example.BTest").classes();

        assertTrue(a.contains("com.example.OnlyA"));
        assertTrue(a.contains("com.example.Shared"), "the finishing class gets the pending probe");
        assertTrue(b.contains("com.example.Shared"), "so does the next class to start");
        assertFalse(b.contains("com.example.OnlyA"), "B must not inherit A's own coverage");
    }

    /** An unattributed probe must reach its neighbours and stop */
    @Test
    public void aBootstrapProbeDoesNotLeakIntoLaterUnrelatedClasses() {
        collector.classCovered("com.example.Bootstrap");

        collector.testClassStarted("com.example.ATest");
        Set<String> a = collector.testClassFinished("com.example.ATest").classes();

        collector.testClassStarted("com.example.BTest");
        collector.testClassFinished("com.example.BTest");

        collector.testClassStarted("com.example.CTest");
        Set<String> c = collector.testClassFinished("com.example.CTest").classes();

        assertTrue(a.contains("com.example.Bootstrap"), "the first class to start absorbs it");
        assertFalse(c.contains("com.example.Bootstrap"), "and it is cleared, not carried forward");
    }

    /** Pool/background threads carry no assignment. Their probes are unattributable, but never droppable. */
    @Test
    public void probesFromAnUnassignedThreadAreKept() throws Exception {
        collector.testClassStarted("com.example.ATest");
        Thread worker = new Thread(() -> collector.classCovered("com.example.TouchedOffThread"));
        worker.start();
        worker.join();

        Set<String> a = collector.testClassFinished("com.example.ATest").classes();
        assertTrue(a.contains("com.example.TouchedOffThread"));
    }

    @Test
    public void classesRunningOnSeparateThreadsKeepSeparateCoverage() throws Exception {
        CyclicBarrier bothInsideTheirClass = new CyclicBarrier(2);
        Map<String, Set<String>> results = new ConcurrentHashMap<>();
        Thread[] threads = new Thread[2];
        for (int i = 0; i < 2; i++) {
            final String test = "com.example.Parallel" + i + "Test";
            final String touched = "com.example.Only" + i;
            threads[i] = new Thread(() -> {
                collector.testClassStarted(test);
                collector.classCovered(touched);
                await(bothInsideTheirClass);
                results.put(test, collector.testClassFinished(test).classes());
            });
            threads[i].start();
        }
        threads[0].join();
        threads[1].join();

        Set<String> first = results.get("com.example.Parallel0Test");
        Set<String> second = results.get("com.example.Parallel1Test");
        assertTrue(first.contains("com.example.Only0"));
        assertFalse(first.contains("com.example.Only1"), "no cross-contamination between threads");
        assertTrue(second.contains("com.example.Only1"));
        assertFalse(second.contains("com.example.Only0"), "no cross-contamination between threads");
    }

    @Test
    public void methodProbesFollowTheSameAttributionModelAsClassProbes() {
        collector.methodCovered("com.example.LoadedDuringBootstrap#<clinit>()V");

        collector.testClassStarted("com.example.ATest");
        collector.methodCovered("com.example.Service#run()V");
        collector.methodCovered("com.example.Teardown#close()V");

        CoverageSnapshot a = collector.testClassFinished("com.example.ATest");
        collector.testClassStarted("com.example.BTest");
        CoverageSnapshot b = collector.testClassFinished("com.example.BTest");

        assertEquals(setOf(new MethodKey("com.example.LoadedDuringBootstrap", "<clinit>", "()V"),
                        new MethodKey("com.example.Service", "run", "()V"),
                        new MethodKey("com.example.Teardown", "close", "()V")),
                a.methods());
        assertTrue(b.methods().isEmpty(), "B inherits none of A's in-window method coverage");
    }

    @Test
    public void classCoverageIsDerivedFromTheOwnersOfCoveredMethods() {
        collector.testClassStarted("com.example.ATest");
        collector.methodCovered("com.example.Service#run()V");
        collector.methodCovered("com.example.Service#stop()V");
        collector.classCovered("com.example.AlsoProbedDirectly");

        CoverageSnapshot a = collector.testClassFinished("com.example.ATest");

        assertEquals(setOf("com.example.Service", "com.example.AlsoProbedDirectly"), a.classes());
        assertEquals(2, a.methods().size(), "two methods of one owner stay two entries");
    }

    @Test
    public void blockCoverageInheritsTheAttributionModelAndImpliesItsMethod() {
        collector.testClassStarted("com.example.ATest");
        collector.blockCovered("com.example.Service#run()V@2");
        collector.blockCovered("com.example.Teardown#close()V@0");

        CoverageSnapshot a = collector.testClassFinished("com.example.ATest");
        collector.testClassStarted("com.example.BTest");
        CoverageSnapshot b = collector.testClassFinished("com.example.BTest");

        assertEquals(setOf(new BlockKey(new MethodKey("com.example.Service", "run", "()V"), 2),
                        new BlockKey(new MethodKey("com.example.Teardown", "close", "()V"), 0)),
                a.blocks());
        assertTrue(a.methods().contains(new MethodKey("com.example.Service", "run", "()V")),
                "a covered block implies its method");
        assertTrue(a.classes().contains("com.example.Service"), "and its method's owner");
        assertTrue(b.blocks().isEmpty(), "B inherits none of A's in-window block coverage");
    }

    @Test
    public void aClassThatStartedButNeverFinishedIsFlushedBySessionFinished() {
        collector.testClassStarted("com.example.ATest");
        collector.classCovered("com.example.Touched");

        Map<String, CoverageSnapshot> flushed = collector.sessionFinished();
        assertEquals(Collections.singleton("com.example.ATest"), flushed.keySet());
        assertEquals(Collections.singleton("com.example.Touched"),
                flushed.get("com.example.ATest").classes());
        // A second flush drains nothing, the class was already removed.
        assertTrue(collector.sessionFinished().isEmpty());
    }

    /** Under parallel-in-JVM execution several classes can be open at once => all must be drained */
    @Test
    public void sessionFinishedDrainsEveryStillOpenClass() {
        collector.testClassStarted("com.example.ATest");
        collector.classCovered("com.example.FromA");
        collector.testClassStarted("com.example.BTest");
        collector.classCovered("com.example.FromB");

        Map<String, CoverageSnapshot> flushed = collector.sessionFinished();
        assertEquals(setOf("com.example.ATest", "com.example.BTest"), flushed.keySet());
        assertTrue(flushed.get("com.example.ATest").classes().contains("com.example.FromA"));
        assertTrue(flushed.get("com.example.BTest").classes().contains("com.example.FromB"));
    }

    @Test
    public void sessionFinishedWorksFromAnotherThread() throws Exception {
        collector.testClassStarted("com.example.ATest");
        collector.classCovered("com.example.Touched");

        Set<String> flushedKeys = ConcurrentHashMap.newKeySet();
        Thread hook = new Thread(() -> flushedKeys.addAll(collector.sessionFinished().keySet()));
        hook.start();
        hook.join();

        assertEquals(Collections.singleton("com.example.ATest"), flushedKeys);
        assertTrue(collector.sessionFinished().isEmpty());
    }

    @SafeVarargs
    private static <T> Set<T> setOf(T... items) {
        return new LinkedHashSet<>(Arrays.asList(items));
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
