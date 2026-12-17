package org.hyrts.next.core.select;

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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HybridRtsFTest {

    private static final MethodKey ADDED = new MethodKey("Service", "newMethod", "()V");

    private static HyRtsConfig configFor(RtsVariant variant) {
        return HyRtsConfig.builder()
                .stateDirectory(Paths.get("target/hybrid-rts-f-test"))
                .rtsVariant(variant)
                .build();
    }

    private static ChangeSet diffUnder(HyRtsConfig config) {
        Map<MethodChangeType, Set<MethodKey>> raw = new LinkedHashMap<>();
        raw.put(MethodChangeType.ADDED_INSTANCE_METHOD, Collections.singleton(ADDED));

        Map<MethodChangeType, Set<MethodKey>> retained =
                new HybridLevelTransformer().transform(raw, config.hybridLevel());

        ChangeSet.Builder builder = ChangeSet.builder().addFileChange(FileChangeType.CHANGED_FILE, "Service");
        for (Map.Entry<MethodChangeType, Set<MethodKey>> entry : retained.entrySet()) {
            for (MethodKey method : entry.getValue()) {
                builder.addMethodChange(entry.getKey(), method);
            }
        }
        return builder.build();
    }

    @Test
    void hyrtsFPromotesAnAddedInstanceMethodToAFileLevelMatch() {
        Map<String, TestCoverage> testCoverage = new LinkedHashMap<>();
        testCoverage.put("CallerTest", new TestCoverage("CallerTest",
                Collections.singleton("Service"),
                Collections.singleton(new MethodKey("Service", "untouched", "()V"))));

        HyRtsConfig hyrtsF = configFor(RtsVariant.HYRTS_F);
        SelectionResult f = new ChangeMatcher(false, false).select(diffUnder(hyrtsF), testCoverage,
                Collections.singleton("CallerTest"), Collections.emptySet(), hyrtsF);

        HyRtsConfig hyrts = configFor(RtsVariant.HYRTS);
        SelectionResult plain = new ChangeMatcher(false, false).select(diffUnder(hyrts), testCoverage,
                Collections.singleton("CallerTest"), Collections.emptySet(), hyrts);

        assertEquals(setOf("CallerTest"), f.selectedTests());
        assertTrue(f.excludedTests().isEmpty());

        assertEquals(setOf("CallerTest"), plain.excludedTests());
        assertTrue(plain.selectedTests().isEmpty());
    }

    @Test
    void hyrtsFPresetIsAimDimAndDisablesTraceRtInfo() {
        HyRtsConfig config = configFor(RtsVariant.HYRTS_F);
        assertEquals(setOf(MethodChangeType.ADDED_INSTANCE_METHOD, MethodChangeType.DELETED_INSTANCE_METHOD),
                new LinkedHashSet<>(config.hybridLevel()));
        assertFalse(config.traceRTInfo());
    }

    @SafeVarargs
    private static <T> Set<T> setOf(T... values) {
        return new LinkedHashSet<>(Arrays.asList(values));
    }
}
