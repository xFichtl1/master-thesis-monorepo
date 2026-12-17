package org.hyrts.next.junit4;

import org.hyrts.next.agent.rt.CoverageCollector;
import org.hyrts.next.agent.rt.CoverageDumper;
import org.hyrts.next.agent.rt.CoverageSnapshot;
import org.hyrts.next.agent.rt.FailedTestRecorder;
import org.hyrts.next.agent.rt.InMemoryCoverageCollector;
import org.hyrts.next.agent.rt.Tracer;
import org.hyrts.next.core.model.TestCoverage;
import org.hyrts.next.core.store.FailedTestStore;
import org.hyrts.next.core.store.FileCoverageStore;
import org.hyrts.next.core.store.StateDirectory;
import org.hyrts.next.junit4.fixture.FixtureAllIgnoredTest;
import org.hyrts.next.junit4.fixture.FixtureBootstrapTest;
import org.hyrts.next.junit4.fixture.FixtureClassAssumptionTest;
import org.hyrts.next.junit4.fixture.FixtureEnclosedTest;
import org.hyrts.next.junit4.fixture.FixtureFailingTest;
import org.hyrts.next.junit4.fixture.FixtureFooTest;
import org.hyrts.next.junit4.fixture.FixtureBarTest;
import org.hyrts.next.junit4.fixture.FixtureParallelATest;
import org.hyrts.next.junit4.fixture.FixtureParallelBTest;
import org.hyrts.next.junit4.fixture.ParallelRendezvous;
import org.junit.After;
import org.junit.Test;
import org.junit.experimental.ParallelComputer;
import org.junit.runner.JUnitCore;
import org.junit.runner.Result;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class HyRtsRunListenerTest {

    @After
    public void uninstall() {
        Tracer.uninstall();
        FailedTestRecorder.uninstall();
    }

    @Test
    public void emitsOneStartFinishPairPerTestClass() {
        List<String> events = new ArrayList<>();
        Tracer.install(new RecordingCollector(events));

        JUnitCore core = new JUnitCore();
        core.addListener(new HyRtsRunListener());
        core.run(FixtureFooTest.class, FixtureBarTest.class);

        assertEquals(java.util.Arrays.asList(
                "started:" + FixtureFooTest.class.getName(),
                "finished:" + FixtureFooTest.class.getName(),
                "started:" + FixtureBarTest.class.getName(),
                "finished:" + FixtureBarTest.class.getName()
        ), events);
    }

    @Test
    public void attributesStaticInitBeforeClassAndAfterClassToTheirOwnTestClass() {
        CapturingCollector collector = new CapturingCollector();
        Tracer.install(collector);

        JUnitCore core = new JUnitCore();
        core.addListener(new HyRtsRunListener());
        core.run(FixtureBootstrapTest.class);

        Set<String> covered = collector.coverageOf(FixtureBootstrapTest.class.getName());
        assertTrue("static-init probe", covered.contains(FixtureBootstrapTest.TOUCHED_IN_CLINIT));
        assertTrue("@BeforeClass probe", covered.contains(FixtureBootstrapTest.TOUCHED_IN_BEFORE_CLASS));
        assertTrue("@Test probe", covered.contains(FixtureBootstrapTest.TOUCHED_IN_TEST));
        assertTrue("@AfterClass probe", covered.contains(FixtureBootstrapTest.TOUCHED_IN_AFTER_CLASS));
    }

    @Test
    public void anAllIgnoredTestClassStillGetsItsOwnClassWindow() {
        List<String> events = new ArrayList<>();
        Tracer.install(new RecordingCollector(events));

        JUnitCore core = new JUnitCore();
        core.addListener(new HyRtsRunListener());
        core.run(FixtureAllIgnoredTest.class, FixtureBarTest.class);

        assertEquals(java.util.Arrays.asList(
                "started:" + FixtureAllIgnoredTest.class.getName(),
                "finished:" + FixtureAllIgnoredTest.class.getName(),
                "started:" + FixtureBarTest.class.getName(),
                "finished:" + FixtureBarTest.class.getName()
        ), events);
    }

    @Test
    public void anAllIgnoredTestClassIsPersistedAsAnEmptyCoverageRecord() throws Exception {
        Path buildOutputDir = Files.createTempDirectory("hyrts-ignored");
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(buildOutputDir));
        Tracer.install(new InMemoryCoverageCollector());
        CoverageDumper.install(store);
        try {
            JUnitCore core = new JUnitCore();
            core.addListener(new HyRtsRunListener());
            core.run(FixtureAllIgnoredTest.class);

            store.commitPending();
            TestCoverage recorded = store.loadAll().get(FixtureAllIgnoredTest.class.getName());
            assertNotNull("the all-@Ignore class has a coverage record at all", recorded);
            assertTrue("and it is empty", recorded.coveredClasses().isEmpty());
        } finally {
            CoverageDumper.uninstall();
        }
    }

    @Test
    public void marksAFailingTestClassRedAndLeavesPassingOnesGreen() throws Exception {
        Path buildOutputDir = Files.createTempDirectory("hyrts-failtest");
        FailedTestStore store = new FailedTestStore(new StateDirectory(buildOutputDir));
        FailedTestRecorder.install(store);

        JUnitCore core = new JUnitCore();
        core.addListener(new HyRtsRunListener());
        core.run(FixtureFooTest.class, FixtureFailingTest.class);

        Set<String> red = store.load();
        assertTrue("the failing class is recorded red", red.contains(FixtureFailingTest.class.getName()));
        assertFalse("the passing class is not red", red.contains(FixtureFooTest.class.getName()));
    }

    @Test
    public void marksAClassSkippedByAnAssumptionRedButNotAnIgnoredOne() throws Exception {
        FailedTestStore store = new FailedTestStore(new StateDirectory(Files.createTempDirectory("hyrts-assume")));
        FailedTestRecorder.install(store);

        JUnitCore core = new JUnitCore();
        core.addListener(new HyRtsRunListener());
        core.run(FixtureClassAssumptionTest.class, FixtureAllIgnoredTest.class);

        Set<String> red = store.load();
        assertTrue("skipped by a class-level assumption", red.contains(FixtureClassAssumptionTest.class.getName()));
        assertFalse("ignored for good", red.contains(FixtureAllIgnoredTest.class.getName()));
    }

    @Test
    public void enclosedMembersFoldIntoTheOuterClassWindow() throws Exception {
        CapturingCollector collector = new CapturingCollector();
        Tracer.install(collector);
        FailedTestStore store = new FailedTestStore(new StateDirectory(Files.createTempDirectory("hyrts-enclosed")));
        FailedTestRecorder.install(store);

        JUnitCore core = new JUnitCore();
        core.addListener(new HyRtsRunListener());
        core.run(FixtureEnclosedTest.class);

        String outer = FixtureEnclosedTest.class.getName();
        assertTrue(collector.coverageOf(outer).contains(FixtureEnclosedTest.TOUCHED_IN_MEMBER));
        assertFalse("no separate member window", collector.byTestClass.containsKey(outer + "$Member"));
        assertEquals(Collections.singleton(outer), store.load());
    }

    @Test
    public void parallelClassesDoNotCrossAttributeCoverage() {
        CapturingCollector collector = new CapturingCollector();
        Tracer.install(collector);
        ParallelRendezvous.barrier = new CyclicBarrier(2);
        try {
            JUnitCore core = new JUnitCore();
            core.addListener(new HyRtsRunListener());
            Result result = core.run(ParallelComputer.classes(),
                    FixtureParallelATest.class, FixtureParallelBTest.class);
            assertTrue("the fixture run itself passed", result.wasSuccessful());

            Set<String> a = collector.coverageOf(FixtureParallelATest.class.getName());
            Set<String> b = collector.coverageOf(FixtureParallelBTest.class.getName());
            assertTrue("A keeps its own @BeforeClass", a.contains(FixtureParallelATest.MARKER_BEFORE_CLASS));
            assertTrue("A keeps its own @Test", a.contains(FixtureParallelATest.MARKER_TEST));
            assertFalse("A did not absorb B's probes", a.contains(FixtureParallelBTest.MARKER_TEST));
            assertTrue("B keeps its own @BeforeClass", b.contains(FixtureParallelBTest.MARKER_BEFORE_CLASS));
            assertTrue("B keeps its own @Test", b.contains(FixtureParallelBTest.MARKER_TEST));
            assertFalse("B did not absorb A's probes", b.contains(FixtureParallelATest.MARKER_TEST));
        } finally {
            ParallelRendezvous.barrier = null;
        }
    }

    @Test
    public void rejectsJUnitOlderThan413() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> HyRtsRunListener.requireSuiteEventSupport("4.12"));
        assertTrue(e.getMessage().contains("4.13"));
    }

    private static final class CapturingCollector implements CoverageCollector {
        private final InMemoryCoverageCollector delegate = new InMemoryCoverageCollector();
        private final Map<String, Set<String>> byTestClass = new ConcurrentHashMap<>();

        Set<String> coverageOf(String testClassName) {
            Set<String> covered = byTestClass.get(testClassName);
            assertNotNull("no coverage recorded for " + testClassName, covered);
            return covered;
        }

        @Override
        public void classCovered(String className) {
            delegate.classCovered(className);
        }

        @Override
        public void methodCovered(String methodKey) {
            delegate.methodCovered(methodKey);
        }

        @Override
        public void blockCovered(String blockKey) {
            delegate.blockCovered(blockKey);
        }

        @Override
        public void testClassStarted(String testClassName) {
            delegate.testClassStarted(testClassName);
        }

        @Override
        public CoverageSnapshot testClassFinished(String testClassName) {
            CoverageSnapshot covered = delegate.testClassFinished(testClassName);
            byTestClass.put(testClassName, covered.classes());
            return covered;
        }

        @Override
        public Map<String, CoverageSnapshot> sessionFinished() {
            return delegate.sessionFinished();
        }
    }

    private static final class RecordingCollector implements CoverageCollector {
        private final List<String> events;

        RecordingCollector(List<String> events) {
            this.events = events;
        }

        @Override
        public void classCovered(String className) {
        }

        @Override
        public void methodCovered(String methodKey) {
        }

        @Override
        public void blockCovered(String blockKey) {
        }

        @Override
        public void testClassStarted(String testClassName) {
            events.add("started:" + testClassName);
        }

        @Override
        public CoverageSnapshot testClassFinished(String testClassName) {
            events.add("finished:" + testClassName);
            return CoverageSnapshot.empty();
        }

        @Override
        public Map<String, CoverageSnapshot> sessionFinished() {
            return Collections.emptyMap();
        }
    }
}
