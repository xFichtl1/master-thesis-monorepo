package org.hyrts.next.core.config;

import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.util.HyRtsException;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HyRtsConfigTest {

    private static final Path STATE_DIR = Paths.get("target");

    @Test
    void requiresStateDirectory() {
        assertThrows(HyRtsException.class, () -> HyRtsConfig.builder().build());
    }

    @Test
    void defaultsToMethCoverageAndOnlineExecutionWithEmptyHybridLevel() {
        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(STATE_DIR).build();

        assertEquals(CoverageLevel.METH, config.coverageLevel());
        assertEquals(ExecutionMode.ONLINE, config.executionMode());
        assertTrue(config.hybridLevel().isEmpty());
        assertTrue(config.traceRTInfo());
        assertFalse(config.traceLib());
        assertFalse(config.debug());
    }

    @Test
    void unsetCoverageLevelIsDerivedFromTheVariant() {
        assertEquals(CoverageLevel.CLASS, configFor(RtsVariant.FRTS).coverageLevel());
        assertEquals(CoverageLevel.METH, configFor(RtsVariant.HYRTS).coverageLevel());
        assertEquals(CoverageLevel.METH, configFor(RtsVariant.HYRTS_F).coverageLevel());
        assertEquals(CoverageLevel.BLOCK, configFor(RtsVariant.HYRTS_B).coverageLevel());
    }

    @Test
    void explicitCoverageLevelOverridesTheVariantDerivation() {
        HyRtsConfig config = HyRtsConfig.builder()
                .stateDirectory(STATE_DIR)
                .rtsVariant(RtsVariant.FRTS)
                .coverageLevel(CoverageLevel.METH)
                .build();

        assertEquals(CoverageLevel.METH, config.coverageLevel());
    }

    private static HyRtsConfig configFor(RtsVariant variant) {
        return HyRtsConfig.builder().stateDirectory(STATE_DIR).rtsVariant(variant).build();
    }

    @Test
    void hyrtsFDefaultsHybridLevelToAimDimAndForcesTraceRTInfoOff() {
        HyRtsConfig config = HyRtsConfig.builder()
                .stateDirectory(STATE_DIR)
                .rtsVariant(RtsVariant.HYRTS_F)
                .build();

        assertEquals(EnumSet.of(MethodChangeType.ADDED_INSTANCE_METHOD,
                MethodChangeType.DELETED_INSTANCE_METHOD), config.hybridLevel());
        assertFalse(config.traceRTInfo());
    }

    @Test
    void explicitHybridLevelOverridesVariantPresetAndForcesTraceRTInfoOffWhenBothAimAndDim() {
        HyRtsConfig config = HyRtsConfig.builder()
                .stateDirectory(STATE_DIR)
                .rtsVariant(RtsVariant.HYRTS)
                .hybridLevel(EnumSet.of(MethodChangeType.ADDED_INSTANCE_METHOD,
                        MethodChangeType.DELETED_INSTANCE_METHOD))
                .build();

        assertFalse(config.traceRTInfo());
    }

    @Test
    void hyrtsBRequiresBlockCoverage() {
        HyRtsException ex = assertThrows(HyRtsException.class, () -> HyRtsConfig.builder()
                .stateDirectory(STATE_DIR)
                .rtsVariant(RtsVariant.HYRTS_B)
                .coverageLevel(CoverageLevel.METH)
                .build());

        assertEquals(HyRtsException.Category.CONFIG, ex.category());
    }

    @Test
    void hyrtsBAcceptsBlockCoverage() {
        HyRtsConfig config = HyRtsConfig.builder()
                .stateDirectory(STATE_DIR)
                .rtsVariant(RtsVariant.HYRTS_B)
                .coverageLevel(CoverageLevel.BLOCK)
                .build();

        assertEquals(CoverageLevel.BLOCK, config.coverageLevel());
    }

    @Test
    void nullRtsVariantMeansRtsDisabled() {
        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(STATE_DIR).build();

        assertEquals(null, config.rtsVariant());
    }

    @Test
    void parsesSettingsCaseInsensitivelyAndNamesTheParameterOnError() {
        assertEquals(RtsVariant.FRTS, HyRtsConfig.parseEnum("rtsVariant", " frts ", RtsVariant.class));
        assertEquals(EnumSet.of(MethodChangeType.ADDED_INSTANCE_METHOD, MethodChangeType.DELETED_INSTANCE_METHOD),
                HyRtsConfig.parseHybridLevel(Arrays.asList("added_instance_method", "DELETED_INSTANCE_METHOD")));

        HyRtsException error = assertThrows(HyRtsException.class,
                () -> HyRtsConfig.parseEnum("rtsVariant", "nope", RtsVariant.class));
        assertTrue(error.getMessage().contains("rtsVariant"), error.getMessage());
    }
}
