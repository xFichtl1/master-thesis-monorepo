package org.hyrts.next.core.select;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.config.RtsVariant;
import org.hyrts.next.core.model.BlockKey;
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

class HybridRtsBTest {

    private static final MethodKey BRANCHY = new MethodKey("Service", "branchy", "(I)V");
    private static final MethodKey UNREFINED = new MethodKey("Service", "opaque", "()V");

    private final RtsStrategy hyrtsB = new ChangeMatcher(false, true);
    private final RtsStrategy hyrts = new ChangeMatcher(false, false);

    /** Service#branchy changed; the diff refined it to block 2 only. */
    private static ChangeSet refinedChange() {
        return ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "Service")
                .addMethodChange(MethodChangeType.CHANGED_INSTANCE_METHOD, BRANCHY)
                .addBlockChange(BRANCHY, 2)
                .build();
    }

    private static TestCoverage covering(String testClass, int... blockIds) {
        Set<BlockKey> blocks = new LinkedHashSet<>();
        for (int id : blockIds) {
            blocks.add(new BlockKey(BRANCHY, id));
        }
        return new TestCoverage(testClass, Collections.singleton("Service"),
                Collections.singleton(BRANCHY), blocks, CoverageLevel.BLOCK, false);
    }

    private static Map<String, TestCoverage> coverageOf(TestCoverage... records) {
        Map<String, TestCoverage> map = new LinkedHashMap<>();
        for (TestCoverage record : records) {
            map.put(record.testClassName(), record);
        }
        return map;
    }

    private SelectionResult select(RtsStrategy strategy, ChangeSet changeSet,
                                    Map<String, TestCoverage> coverage) {
        return strategy.select(changeSet, coverage, coverage.keySet(), Collections.emptySet(),
                configFor(strategy == hyrtsB ? RtsVariant.HYRTS_B : RtsVariant.HYRTS));
    }

    private static HyRtsConfig configFor(RtsVariant variant) {
        return HyRtsConfig.builder()
                .stateDirectory(Paths.get("target/hybrid-rts-b-test"))
                .rtsVariant(variant)
                .build();
    }

    @Test
    void onlyTheTestThatRanTheChangedBlockIsSelected() {
        Map<String, TestCoverage> coverage =
                coverageOf(covering("CoveringTest", 0, 1, 2), covering("ShallowTest", 0, 1));

        SelectionResult withBlocks = select(hyrtsB, refinedChange(), coverage);
        SelectionResult withoutBlocks = select(hyrts, refinedChange(), coverage);

        assertEquals(Collections.singleton("CoveringTest"), withBlocks.selectedTests());
        assertEquals(Collections.singleton("ShallowTest"), withBlocks.excludedTests());
        assertEquals(new LinkedHashSet<>(Arrays.asList("CoveringTest", "ShallowTest")),
                withoutBlocks.selectedTests(), "HyRTS cannot tell them apart - that is the baseline");
    }

    @Test
    void anUnrefinedMethodStillMatchesAtMethodLevel() {
        ChangeSet changeSet = ChangeSet.builder()
                .addFileChange(FileChangeType.CHANGED_FILE, "Service")
                .addMethodChange(MethodChangeType.CHANGED_INSTANCE_METHOD, UNREFINED)
                .addMethodChange(MethodChangeType.CHANGED_INSTANCE_METHOD, BRANCHY)
                .addBlockChange(BRANCHY, 2)
                .build();
        TestCoverage shallow = new TestCoverage("ShallowTest", Collections.singleton("Service"),
                new LinkedHashSet<>(Arrays.asList(BRANCHY, UNREFINED)),
                Collections.singleton(new BlockKey(BRANCHY, 0)), CoverageLevel.BLOCK, false);

        SelectionResult result = select(hyrtsB, changeSet, coverageOf(shallow));

        assertEquals(Collections.singleton("ShallowTest"), result.selectedTests(),
                "it missed branchy's changed block but covered the unrefinable method");
    }

    @Test
    void aRecordWithoutBlockDataDegradesToMethodMatching() {
        TestCoverage methodLevel = new TestCoverage("LegacyRecordTest", Collections.singleton("Service"),
                Collections.singleton(BRANCHY), CoverageLevel.METH, false);

        SelectionResult result = select(hyrtsB, refinedChange(), coverageOf(methodLevel));

        assertEquals(Collections.singleton("LegacyRecordTest"), result.selectedTests());
        assertTrue(result.excludedTests().isEmpty());
    }

    @Test
    void aTestThatTouchesNothingChangedIsStillExcluded() {
        TestCoverage unrelated = new TestCoverage("OtherTest", Collections.singleton("Untouched"),
                Collections.singleton(new MethodKey("Untouched", "m", "()V")),
                Collections.singleton(new BlockKey(new MethodKey("Untouched", "m", "()V"), 0)),
                CoverageLevel.BLOCK, false);

        SelectionResult result = select(hyrtsB, refinedChange(), coverageOf(unrelated));

        assertEquals(Collections.singleton("OtherTest"), result.excludedTests());
    }

    @Test
    void theChangedFileItselfDoesNotSelectATestThatMissedTheBlock() {
        SelectionResult result = select(hyrtsB, refinedChange(), coverageOf(covering("ShallowTest", 0)));

        assertEquals(Collections.singleton("ShallowTest"), result.excludedTests());
    }
}
