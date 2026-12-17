package org.hyrts.next.core.select;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.model.ChangeSet;
import org.hyrts.next.core.model.FileChangeType;
import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.model.TestCoverage;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HybridRtsTest {

    private static final HyRtsConfig CONFIG =
            HyRtsConfig.builder().stateDirectory(Paths.get("target/hybrid-rts-test")).build();

    @Test
    void newTestWithNoStoredCoverageIsAlwaysSelected() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("FooTest",
                new TestCoverage("FooTest", Collections.singleton("Foo"), Collections.emptySet()));

        Set<String> currentTestClasses = new LinkedHashSet<>();
        currentTestClasses.add("FooTest");
        currentTestClasses.add("BarTest");

        ChangeSet noChanges = ChangeSet.builder().build();

        SelectionResult result = new ChangeMatcher(false, false).select(noChanges, testCoverage, currentTestClasses, Collections.emptySet(), CONFIG);

        assertTrue(result.newTests().contains("BarTest"));
        assertTrue(result.selectedTests().contains("BarTest"));
        assertFalse(result.excludedTests().contains("BarTest"));

        assertFalse(result.newTests().contains("FooTest"));
        assertTrue(result.excludedTests().contains("FooTest"));
    }

    @Test
    void coverageForDeletedTestClassIsIgnoredNotExcluded() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("FooTest",
                new TestCoverage("FooTest", Collections.singleton("Foo"), Collections.emptySet()));
        testCoverage.put("DeletedTest",
                new TestCoverage("DeletedTest", Collections.singleton("Deleted"), Collections.emptySet()));

        // DeletedTest is no longer part of the current build - only FooTest remains
        Set<String> currentTestClasses = Collections.singleton("FooTest");

        ChangeSet noChanges = ChangeSet.builder().build();

        SelectionResult result = new ChangeMatcher(false, false).select(noChanges, testCoverage, currentTestClasses, Collections.emptySet(), CONFIG);

        assertFalse(result.selectedTests().contains("DeletedTest"));
        assertFalse(result.excludedTests().contains("DeletedTest"));
        assertFalse(result.newTests().contains("DeletedTest"));
        assertTrue(result.excludedTests().contains("FooTest"));
    }

    @Test
    void newAndObsoleteTestsCanCoexistWithAffectedAndUnaffectedKnownTests() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("AffectedTest",
                new TestCoverage("AffectedTest", Collections.singleton("Changed"), Collections.emptySet()));
        testCoverage.put("UnaffectedTest",
                new TestCoverage("UnaffectedTest", Collections.singleton("Untouched"), Collections.emptySet()));
        testCoverage.put("DeletedTest",
                new TestCoverage("DeletedTest", Collections.singleton("Deleted"), Collections.emptySet()));

        Set<String> currentTestClasses = new LinkedHashSet<>();
        currentTestClasses.add("AffectedTest");
        currentTestClasses.add("UnaffectedTest");
        currentTestClasses.add("NewTest");

        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "Changed")
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage, currentTestClasses, Collections.emptySet(), CONFIG);

        assertEquals(setOf("AffectedTest", "NewTest"), result.selectedTests());
        assertEquals(setOf("UnaffectedTest"), result.excludedTests());
        assertEquals(setOf("NewTest"), result.newTests());
    }

    @Test
    void stillRedTestIsForceSelectedEvenWhenUnaffected() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("RedTest",
                new TestCoverage("RedTest", Collections.singleton("Untouched"), Collections.emptySet()));
        testCoverage.put("GreenTest",
                new TestCoverage("GreenTest", Collections.singleton("AlsoUntouched"), Collections.emptySet()));

        Set<String> currentTestClasses = new LinkedHashSet<>();
        currentTestClasses.add("RedTest");
        currentTestClasses.add("GreenTest");

        // No code change: on the diff alone both would be excluded. RedTest failed last run
        ChangeSet noChanges = ChangeSet.builder().build();
        Set<String> failedTests = Collections.singleton("RedTest");

        SelectionResult result =
                new ChangeMatcher(false, false).select(noChanges, testCoverage, currentTestClasses, failedTests, CONFIG);

        assertTrue(result.selectedTests().contains("RedTest"));
        assertFalse(result.excludedTests().contains("RedTest"));
        assertFalse(result.newTests().contains("RedTest"));
        assertTrue(result.excludedTests().contains("GreenTest"));
    }

    @Test
    void redTestNoLongerPresentIsDroppedNotSelected() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("FooTest",
                new TestCoverage("FooTest", Collections.singleton("Foo"), Collections.emptySet()));

        Set<String> currentTestClasses = Collections.singleton("FooTest");
        ChangeSet noChanges = ChangeSet.builder().build();
        // DeletedRedTest failed last run but the test class is gone now
        Set<String> failedTests = Collections.singleton("DeletedRedTest");

        SelectionResult result =
                new ChangeMatcher(false, false).select(noChanges, testCoverage, currentTestClasses, failedTests, CONFIG);

        assertFalse(result.selectedTests().contains("DeletedRedTest"));
        assertFalse(result.excludedTests().contains("DeletedRedTest"));
        assertTrue(result.excludedTests().contains("FooTest"));
    }

    @Test
    void changedTestClassIsSelectedEvenWithoutSelfCoverage() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("FooTest",
                new TestCoverage("FooTest", Collections.singleton("Foo"), Collections.emptySet()));
        testCoverage.put("BarTest",
                new TestCoverage("BarTest", Collections.singleton("Bar"), Collections.emptySet()));

        Set<String> currentTestClasses = setOf("FooTest", "BarTest");

        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "FooTest")
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage, currentTestClasses,
                Collections.emptySet(), CONFIG);

        assertEquals(setOf("FooTest"), result.selectedTests());
        assertEquals(setOf("BarTest"), result.excludedTests());
        assertTrue(result.newTests().isEmpty());
    }

    @Test
    void testClassWithChangedHeaderIsSelected() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("FooTest",
                new TestCoverage("FooTest", Collections.singleton("Foo"), Collections.emptySet()));

        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CLASS_HEADER_CHANGE, "FooTest")
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage,
                Collections.singleton("FooTest"), Collections.emptySet(), CONFIG);

        assertTrue(result.selectedTests().contains("FooTest"));
        assertTrue(result.excludedTests().isEmpty());
    }

    @Test
    void changedFileWithAMethodResidueIsMatchedAtMethodLevelOnly() {
        MethodKey changedMethod = new MethodKey("Service", "foo", "()V");
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("FooTest", new TestCoverage("FooTest",
                Collections.singleton("Service"), Collections.singleton(changedMethod)));
        testCoverage.put("BarTest", new TestCoverage("BarTest",
                Collections.singleton("Service"),
                Collections.singleton(new MethodKey("Service", "bar", "()V"))));

        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "Service")
                .addMethodChange(MethodChangeType.CHANGED_INSTANCE_METHOD, changedMethod)
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage,
                setOf("FooTest", "BarTest"), Collections.emptySet(), CONFIG);

        assertEquals(setOf("FooTest"), result.selectedTests());
        assertEquals(setOf("BarTest"), result.excludedTests());
    }

    @Test
    void changedStaticInitializerMatchesEveryTestThatUsedTheClass() {
        MethodKey clinit = new MethodKey("Limits", "<clinit>", "()V");
        MethodKey limit = new MethodKey("Limits", "limit", "()I");
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("FirstTest", new TestCoverage("FirstTest",
                Collections.singleton("Limits"), new LinkedHashSet<>(Arrays.asList(clinit, limit))));
        testCoverage.put("LaterTest", new TestCoverage("LaterTest",
                Collections.singleton("Limits"), Collections.singleton(limit)));
        testCoverage.put("UnrelatedTest", new TestCoverage("UnrelatedTest",
                Collections.singleton("Other"), Collections.singleton(new MethodKey("Other", "x", "()V"))));

        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "Limits")
                .addMethodChange(MethodChangeType.CHANGED_STATIC_INITIALIZER, clinit)
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage,
                setOf("FirstTest", "LaterTest", "UnrelatedTest"), Collections.emptySet(), CONFIG);

        assertEquals(setOf("FirstTest", "LaterTest"), result.selectedTests());
        assertEquals(setOf("UnrelatedTest"), result.excludedTests());
    }

    @Test
    void changedFileWithNoMethodResidueStillMatchesAtFileLevel() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("FooTest", new TestCoverage("FooTest", Collections.singleton("Service"),
                Collections.singleton(new MethodKey("Service", "untouched", "()V"))));

        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "Service")
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage,
                Collections.singleton("FooTest"), Collections.emptySet(), CONFIG);

        assertEquals(setOf("FooTest"), result.selectedTests());
        assertTrue(result.excludedTests().isEmpty());
    }

    @Test
    void methodlessCoverageRecordFallsBackToFileLevelMatching() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("LegacyRecordTest", new TestCoverage("LegacyRecordTest",
                Collections.singleton("Service"), Collections.emptySet()));

        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "Service")
                .addMethodChange(MethodChangeType.CHANGED_INSTANCE_METHOD,
                        new MethodKey("Service", "foo", "()V"))
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage,
                Collections.singleton("LegacyRecordTest"), Collections.emptySet(), CONFIG);

        assertEquals(setOf("LegacyRecordTest"), result.selectedTests());
    }

    @Test
    void classLevelCoverageKeepsFullFileLevelMatching() {
        HyRtsConfig classLevel = HyRtsConfig.builder()
                .stateDirectory(Paths.get("target/hybrid-rts-test"))
                .coverageLevel(CoverageLevel.CLASS)
                .build();

        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("FooTest", new TestCoverage("FooTest", Collections.singleton("Service"),
                Collections.singleton(new MethodKey("Service", "bar", "()V"))));

        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "Service")
                .addMethodChange(MethodChangeType.CHANGED_INSTANCE_METHOD,
                        new MethodKey("Service", "foo", "()V"))
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage,
                Collections.singleton("FooTest"), Collections.emptySet(), classLevel);

        assertEquals(setOf("FooTest"), result.selectedTests());
    }

    @Test
    void deletedClassIsAlwaysMatchedAtFileLevel() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("FooTest", new TestCoverage("FooTest", Collections.singleton("Gone"),
                Collections.singleton(new MethodKey("Gone", "untouched", "()V"))));

        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.DELETED_FILE, "Gone")
                .addMethodChange(MethodChangeType.DELETED_INSTANCE_METHOD,
                        new MethodKey("Gone", "other", "()V"))
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage,
                Collections.singleton("FooTest"), Collections.emptySet(), CONFIG);

        assertEquals(setOf("FooTest"), result.selectedTests());
    }

    @Test
    void lookupChangeIsMatchedAgainstTheReceiverTypeWhenRecorded() {
        MethodKey inherited = new MethodKey("Base", "m", "()V");
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("SubTest", withRTInfo("SubTest", inherited,
                new MethodKey("Sub", "m", "()V")));
        testCoverage.put("OtherTest", withRTInfo("OtherTest", inherited,
                new MethodKey("Other", "m", "()V")));

        ChangeSet changeSet = ChangeSet.builder()
                .addLookupChange("Sub", inherited)
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage,
                setOf("SubTest", "OtherTest"), Collections.emptySet(), CONFIG);

        assertEquals(setOf("SubTest"), result.selectedTests());
        assertEquals(setOf("OtherTest"), result.excludedTests());
    }

    @Test
    void lookupChangeFallsBackToTheDeclaringTypeWhenNoReceiverTypesWereRecorded() {
        MethodKey inherited = new MethodKey("Base", "m", "()V");
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("SubTest", new TestCoverage("SubTest", Collections.singleton("Base"),
                Collections.singleton(inherited)));

        ChangeSet changeSet = ChangeSet.builder()
                .addLookupChange("Sub", inherited)
                .build();

        SelectionResult result = new ChangeMatcher(false, false).select(changeSet, testCoverage,
                Collections.singleton("SubTest"), Collections.emptySet(), CONFIG);

        assertEquals(setOf("SubTest"), result.selectedTests());
    }

    private static TestCoverage withRTInfo(String testClass, MethodKey declaring, MethodKey receiver) {
        Set<MethodKey> methods = new LinkedHashSet<>(Arrays.asList(declaring, receiver));
        Set<String> classes = setOf(declaring.ownerClassName(), receiver.ownerClassName());
        return new TestCoverage(testClass, classes, methods, CoverageLevel.METH, true);
    }

    private static Set<String> setOf(String... values) {
        return new LinkedHashSet<>(Arrays.asList(values));
    }
}
