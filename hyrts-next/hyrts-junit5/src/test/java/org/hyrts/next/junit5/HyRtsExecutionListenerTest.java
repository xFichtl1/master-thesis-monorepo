package org.hyrts.next.junit5;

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
import org.hyrts.next.junit5.fixture.FixtureAbortedTest;
import org.hyrts.next.junit5.fixture.FixtureBarTest;
import org.hyrts.next.junit5.fixture.FixtureBootstrapTest;
import org.hyrts.next.junit5.fixture.FixtureClassAbortedTest;
import org.hyrts.next.junit5.fixture.FixtureConditionallySkippedTest;
import org.hyrts.next.junit5.fixture.FixtureDisabledTest;
import org.hyrts.next.junit5.fixture.FixtureFailingTest;
import org.hyrts.next.junit5.fixture.FixtureFooTest;
import org.hyrts.next.junit5.fixture.FixtureNestedTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherConfig;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HyRtsExecutionListenerTest {

    @AfterEach
    void uninstall() {
        Tracer.uninstall();
        FailedTestRecorder.uninstall();
        CoverageDumper.uninstall();
    }

    /**
     * One start/finish pair per class
     */
    @Test
    void emitsOneStartFinishPairPerTestClassAndNoMethodEvents() {
        List<String> events = new ArrayList<>();
        Tracer.install(new RecordingCollector(events));

        run(FixtureFooTest.class, FixtureBarTest.class);

        assertEquals(Arrays.asList(
                "started:" + FixtureFooTest.class.getName(),
                "finished:" + FixtureFooTest.class.getName(),
                "started:" + FixtureBarTest.class.getName(),
                "finished:" + FixtureBarTest.class.getName()
        ), events);
    }

    @Test
    void attributesBeforeAllStaticInitAndAfterAllToTheirOwnClassOnly() {
        CapturingCollector collector = new CapturingCollector();
        Tracer.install(collector);

        run(FixtureBootstrapTest.class, FixtureBarTest.class);

        Set<String> covered = collector.coverageOf(FixtureBootstrapTest.class.getName());
        assertTrue(covered.contains(FixtureBootstrapTest.TOUCHED_IN_CLINIT), "static-init probe");
        assertTrue(covered.contains(FixtureBootstrapTest.TOUCHED_IN_BEFORE_ALL), "@BeforeAll probe");
        assertTrue(covered.contains(FixtureBootstrapTest.TOUCHED_IN_TEST), "@Test probe");
        assertTrue(covered.contains(FixtureBootstrapTest.TOUCHED_IN_AFTER_ALL), "@AfterAll probe");
        assertEquals(java.util.Collections.emptySet(), collector.coverageOf(FixtureBarTest.class.getName()),
                "nothing may leak into the next class - the Platform gives us the real boundary");
    }

    @Test
    void nestedClassesFoldIntoTheTopLevelClass() {
        CapturingCollector collector = new CapturingCollector();
        Tracer.install(collector);

        run(FixtureNestedTest.class);

        assertEquals(java.util.Collections.singletonList(FixtureNestedTest.class.getName()),
                new ArrayList<>(collector.byTestClass.keySet()),
                "exactly one coverage record, keyed by the top-level class");
        Set<String> covered = collector.coverageOf(FixtureNestedTest.class.getName());
        assertTrue(covered.contains(FixtureNestedTest.TOUCHED_IN_OUTER), "top-level @Test probe");
        assertTrue(covered.contains(FixtureNestedTest.TOUCHED_IN_INNER), "@Nested @Test probe");
        assertTrue(covered.contains(FixtureNestedTest.TOUCHED_IN_DEEPER), "doubly @Nested @Test probe");
    }

    @Test
    void aDisabledTestClassStillGetsItsOwnClassWindow() {
        List<String> events = new ArrayList<>();
        Tracer.install(new RecordingCollector(events));

        run(FixtureDisabledTest.class, FixtureBarTest.class);

        assertEquals(Arrays.asList(
                "started:" + FixtureDisabledTest.class.getName(),
                "finished:" + FixtureDisabledTest.class.getName(),
                "started:" + FixtureBarTest.class.getName(),
                "finished:" + FixtureBarTest.class.getName()
        ), events);
    }

    @Test
    void aDisabledTestClassIsPersistedAsAnEmptyCoverageRecord() throws Exception {
        Path stateDir = Files.createTempDirectory("hyrts-disabled");
        FileCoverageStore store = new FileCoverageStore(new StateDirectory(stateDir));
        Tracer.install(new InMemoryCoverageCollector());
        CoverageDumper.install(store);

        run(FixtureDisabledTest.class);

        store.commitPending();
        TestCoverage recorded = store.loadAll().get(FixtureDisabledTest.class.getName());
        assertNotNull(recorded, "the @Disabled class has a coverage record at all");
        assertTrue(recorded.coveredClasses().isEmpty(), "and it is empty");
    }

    @Test
    void marksAFailingTestClassRedButNotAnAbortedOne() throws Exception {
        Path stateDir = Files.createTempDirectory("hyrts-failtest");
        FailedTestStore store = new FailedTestStore(new StateDirectory(stateDir));
        FailedTestRecorder.install(store);

        run(FixtureFooTest.class, FixtureFailingTest.class, FixtureAbortedTest.class);

        Set<String> red = store.load();
        assertTrue(red.contains(FixtureFailingTest.class.getName()), "the failing class is recorded red");
        assertFalse(red.contains(FixtureFooTest.class.getName()), "the passing class is not red");
        assertFalse(red.contains(FixtureAbortedTest.class.getName()), "an unmet assumption is a skip, not a failure");
    }

    @Test
    void marksRuntimeSkippedAndClassAbortedTestClassesRedButNotADisabledOne() throws Exception {
        Path stateDir = Files.createTempDirectory("hyrts-skiptest");
        FailedTestStore store = new FailedTestStore(new StateDirectory(stateDir));
        FailedTestRecorder.install(store);

        run(FixtureConditionallySkippedTest.class, FixtureClassAbortedTest.class, FixtureDisabledTest.class);

        Set<String> red = store.load();
        assertTrue(red.contains(FixtureConditionallySkippedTest.class.getName()), "skipped by a runtime condition");
        assertTrue(red.contains(FixtureClassAbortedTest.class.getName()), "aborted in @BeforeAll");
        assertFalse(red.contains(FixtureDisabledTest.class.getName()), "@Disabled is a skip for good");
    }

    private static void run(Class<?>... testClasses) {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(Arrays.stream(testClasses).map(DiscoverySelectors::selectClass).toArray(
                        org.junit.platform.engine.DiscoverySelector[]::new))
                .build();
        Launcher launcher = LauncherFactory.create(LauncherConfig.builder()
                .enableTestExecutionListenerAutoRegistration(false)
                .build());
        launcher.execute(request, new HyRtsExecutionListener());
    }

    private static final class CapturingCollector implements CoverageCollector {
        private final InMemoryCoverageCollector delegate = new InMemoryCoverageCollector();
        private final Map<String, Set<String>> byTestClass = new LinkedHashMap<>();

        Set<String> coverageOf(String testClassName) {
            Set<String> covered = byTestClass.get(testClassName);
            assertNotNull(covered, "no coverage recorded for " + testClassName);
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
            return new LinkedHashMap<>();
        }
    }
}
