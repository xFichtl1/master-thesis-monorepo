package org.hyrts.next.core.select;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.config.RtsVariant;
import org.hyrts.next.core.diff.HybridLevelTransformer;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileLevelRtsTest {

    private static final MethodKey CHANGED = new MethodKey("Service", "foo", "()V");

    private static HyRtsConfig configFor(RtsVariant variant, CoverageLevel level) {
        return HyRtsConfig.builder()
                .stateDirectory(Paths.get("target/file-level-rts-test"))
                .rtsVariant(variant)
                .coverageLevel(level)
                .build();
    }

    /** CallerTest depends on Service at file level but calls only an unrelated method. */
    private static Map<String, TestCoverage> callerTestCoverage() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("CallerTest", new TestCoverage("CallerTest",
                Collections.singleton("Service"),
                Collections.singleton(new MethodKey("Service", "untouched", "()V"))));
        return testCoverage;
    }

    @Test
    void frtsPresetTransformsEveryClassifiedChangeTypeToFileLevel() {
        Set<MethodChangeType> preset = RtsVariant.FRTS.defaultHybridLevel();

        for (MethodChangeType type : MethodChangeType.values()) {
            if (type == MethodChangeType.LOOKUP_CHANGE) {
                assertTrue(!preset.contains(type), "LOOKUP_CHANGE is derived, never a hybridLevel letter");
            } else {
                assertTrue(preset.contains(type), type + " must be transformed under FRTS");
            }
        }

        Map<MethodChangeType, Set<MethodKey>> raw = new LinkedHashMap<>();
        raw.put(MethodChangeType.CHANGED_INSTANCE_METHOD, Collections.singleton(CHANGED));
        assertTrue(new HybridLevelTransformer().transform(raw, preset).isEmpty(),
                "the FRTS preset must leave no method-level change for LC computation to run on");
    }

    @Test
    void frtsMatchesAtFileLevelEvenForAMethodLevelRecordWithAResidue() {
        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "Service")
                .addMethodChange(MethodChangeType.CHANGED_INSTANCE_METHOD, CHANGED)
                .build();
        Map<String, TestCoverage> testCoverage = callerTestCoverage();
        Set<String> current = Collections.singleton("CallerTest");

        HyRtsConfig frts = configFor(RtsVariant.FRTS, CoverageLevel.METH);
        SelectionResult file = new ChangeMatcher(true, false)
                .select(changeSet, testCoverage, current, Collections.emptySet(), frts);

        HyRtsConfig hyrts = configFor(RtsVariant.HYRTS, CoverageLevel.METH);
        SelectionResult hybrid = new ChangeMatcher(false, false)
                .select(changeSet, testCoverage, current, Collections.emptySet(), hyrts);

        assertEquals(setOf("CallerTest"), file.selectedTests());
        assertTrue(file.excludedTests().isEmpty());

        assertEquals(setOf("CallerTest"), hybrid.excludedTests());
        assertTrue(hybrid.selectedTests().isEmpty());
    }

    @Test
    void frtsStillExcludesATestWithNoFileLevelDependencyOnAnyChange() {
        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "Service")
                .build();
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("OtherTest", new TestCoverage("OtherTest",
                Collections.singleton("Unrelated"),
                Collections.singleton(new MethodKey("Unrelated", "x", "()V"))));

        SelectionResult result = new ChangeMatcher(true, false).select(changeSet, testCoverage,
                Collections.singleton("OtherTest"), Collections.emptySet(),
                configFor(RtsVariant.FRTS, CoverageLevel.METH));

        assertEquals(setOf("OtherTest"), result.excludedTests());
        assertTrue(result.selectedTests().isEmpty());
    }

    @Test
    void newAndStillRedTestsAreStillForceSelectedUnderFrts() {
        SelectionResult result = new ChangeMatcher(true, false).select(ChangeSet.builder().build(),
                callerTestCoverage(), setOf("CallerTest", "BrandNewTest"),
                Collections.singleton("CallerTest"),
                configFor(RtsVariant.FRTS, CoverageLevel.METH));

        assertEquals(setOf("BrandNewTest"), result.newTests());
        assertEquals(setOf("BrandNewTest", "CallerTest"), result.selectedTests());
        assertTrue(result.excludedTests().isEmpty());
    }

    @SafeVarargs
    private static <T> Set<T> setOf(T... values) {
        return new LinkedHashSet<>(Arrays.asList(values));
    }
}
