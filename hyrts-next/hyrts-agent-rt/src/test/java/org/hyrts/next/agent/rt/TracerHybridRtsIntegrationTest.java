package org.hyrts.next.agent.rt;

import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.model.ChangeSet;
import org.hyrts.next.core.model.FileChangeType;
import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.model.TestCoverage;
import org.hyrts.next.core.select.RtsStrategyFactory;
import org.hyrts.next.core.select.SelectionResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class TracerHybridRtsIntegrationTest {

    @AfterEach
    public void uninstall() {
        Tracer.uninstall();
    }

    @Test
    public void probesWithNoInstalledCollectorAreNoOps() {
        assertEquals(Collections.emptySet(), TestLifecycleBridge.testClassFinished("anything").classes());
        Tracer.traceClassCov("org.example.Foo");
        assertEquals(Collections.emptyMap(), TestLifecycleBridge.sessionFinished());
    }

    @Test
    public void recordedClassCoverageDrivesRealSelection() {
        Tracer.install(new InMemoryCoverageCollector());

        TestLifecycleBridge.testClassStarted("org.example.FooTest");
        Tracer.traceClassCov("org.example.Foo");
        Set<String> fooTestCoverage = TestLifecycleBridge.testClassFinished("org.example.FooTest").classes();

        TestLifecycleBridge.testClassStarted("org.example.BarTest");
        Tracer.traceClassCov("org.example.Bar");
        Set<String> barTestCoverage = TestLifecycleBridge.testClassFinished("org.example.BarTest").classes();

        assertEquals(Collections.singleton("org.example.Foo"), fooTestCoverage);
        assertEquals(Collections.singleton("org.example.Bar"), barTestCoverage);

        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("org.example.FooTest",
                new TestCoverage("org.example.FooTest", fooTestCoverage, Collections.emptySet()));
        testCoverage.put("org.example.BarTest",
                new TestCoverage("org.example.BarTest", barTestCoverage, Collections.emptySet()));

        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "org.example.Foo")
                .build();

        HyRtsConfig config = HyRtsConfig.builder()
                .stateDirectory(Paths.get("target/tracer-hybrid-rts-integration-test"))
                .build();
        SelectionResult result =
                RtsStrategyFactory.create(config).select(changeSet, testCoverage, testCoverage.keySet(), Collections.emptySet(), config);

        assertTrue(result.selectedTests().contains("org.example.FooTest"));
        assertTrue(result.excludedTests().contains("org.example.BarTest"));
    }

    @Test
    public void recordedMethodCoverageDrivesMethodLevelSelection() {
        Tracer.install(new InMemoryCoverageCollector());

        TestLifecycleBridge.testClassStarted("org.example.FooTest");
        Tracer.traceMethCov("org.example.Service#foo()V");
        CoverageSnapshot foo = TestLifecycleBridge.testClassFinished("org.example.FooTest");

        TestLifecycleBridge.testClassStarted("org.example.BarTest");
        Tracer.traceMethCov("org.example.Service#bar()V");
        CoverageSnapshot bar = TestLifecycleBridge.testClassFinished("org.example.BarTest");

        assertEquals(Collections.singleton("org.example.Service"), foo.classes(),
                "class coverage is derived from the method owner, no class probe needed");

        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("org.example.FooTest",
                new TestCoverage("org.example.FooTest", foo.classes(), foo.methods()));
        testCoverage.put("org.example.BarTest",
                new TestCoverage("org.example.BarTest", bar.classes(), bar.methods()));

        ChangeSet changeSet = ChangeSet.builder()
                .addMethodChange(MethodChangeType.CHANGED_INSTANCE_METHOD,
                        new MethodKey("org.example.Service", "foo", "()V"))
                .build();

        HyRtsConfig config = HyRtsConfig.builder()
                .stateDirectory(Paths.get("target/tracer-hybrid-rts-integration-test"))
                .build();
        SelectionResult result =
                RtsStrategyFactory.create(config).select(changeSet, testCoverage, testCoverage.keySet(), Collections.emptySet(), config);

        assertTrue(result.selectedTests().contains("org.example.FooTest"));
        assertTrue(result.excludedTests().contains("org.example.BarTest"),
                "BarTest covers the same class but a different method");
    }
}
