package org.hyrts.next.core.select;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.config.RtsVariant;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class RtsStrategyFactoryTest {

    private static final Path STATE_DIR = Paths.get("target/rts-strategy-factory-test");

    @Test
    void nullVariantDefaultsToHybridMatching() {
        assertMatcher(RtsStrategyFactory.create(HyRtsConfig.builder().stateDirectory(STATE_DIR).build()), false, false);
    }

    @Test
    void hyrtsAndHyrtsFUseHybridMatching() {
        assertMatcher(RtsStrategyFactory.create(configFor(RtsVariant.HYRTS)), false, false);
        assertMatcher(RtsStrategyFactory.create(configFor(RtsVariant.HYRTS_F)), false, false);
    }

    @Test
    void frtsUsesFileLevelMatching() {
        assertMatcher(RtsStrategyFactory.create(configFor(RtsVariant.FRTS)), true, false);
    }

    @Test
    void hyrtsBUsesBlockMatching() {
        assertMatcher(RtsStrategyFactory.create(configFor(RtsVariant.HYRTS_B)), false, true);
    }

    private static void assertMatcher(RtsStrategy strategy, boolean fileLevel, boolean block) {
        ChangeMatcher matcher = assertInstanceOf(ChangeMatcher.class, strategy);
        assertEquals(fileLevel, matcher.fileLevelMatching);
        assertEquals(block, matcher.blockMatching);
    }

    private static HyRtsConfig configFor(RtsVariant variant) {
        return HyRtsConfig.builder()
                .stateDirectory(STATE_DIR)
                .rtsVariant(variant)
                .coverageLevel(CoverageLevel.BLOCK)
                .build();
    }
}
