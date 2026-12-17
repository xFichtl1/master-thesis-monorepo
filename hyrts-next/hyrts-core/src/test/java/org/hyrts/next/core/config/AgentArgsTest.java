package org.hyrts.next.core.config;

import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.util.HyRtsException;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentArgsTest {

    @Test
    void roundTripsDefaultConfig() {
        HyRtsConfig original = HyRtsConfig.builder()
                .stateDirectory(Paths.get("target"))
                .build();

        HyRtsConfig decoded = AgentArgs.decode(AgentArgs.encode(original));

        assertEquals(original.rtsVariant(), decoded.rtsVariant());
        assertEquals(original.coverageLevel(), decoded.coverageLevel());
        assertEquals(original.executionMode(), decoded.executionMode());
        assertEquals(original.hybridLevel(), decoded.hybridLevel());
        assertEquals(original.traceLib(), decoded.traceLib());
        assertEquals(original.traceRTInfo(), decoded.traceRTInfo());
        assertEquals(original.debug(), decoded.debug());
        assertEquals(original.stateDirectory(), decoded.stateDirectory());
        assertEquals(original.includePatterns(), decoded.includePatterns());
        assertEquals(original.excludePatterns(), decoded.excludePatterns());
        assertEquals(original.projectRoots(), decoded.projectRoots());
    }

    @Test
    void roundTripsProjectRoots() {
        HyRtsConfig original = HyRtsConfig.builder()
                .stateDirectory(Paths.get("target"))
                .projectRoots(Arrays.asList("/repo/lib/build/libs/lib.jar",
                        "/repo/util/build/classes/java/main"))
                .build();

        HyRtsConfig decoded = AgentArgs.decode(AgentArgs.encode(original));

        assertEquals(original.projectRoots(), decoded.projectRoots());
    }

    @Test
    void roundTripsHyRtsFWithHybridLevelAndPatterns() {
        HyRtsConfig original = HyRtsConfig.builder()
                .stateDirectory(Paths.get("build", "out"))
                .rtsVariant(RtsVariant.HYRTS_F)
                .traceLib(true)
                .debug(true)
                .includePatterns(Arrays.asList("com/example/**", "org/foo/*"))
                .excludePatterns(Arrays.asList("com/example/generated/**"))
                .build();

        String encoded = AgentArgs.encode(original);
        HyRtsConfig decoded = AgentArgs.decode(encoded);

        assertEquals(RtsVariant.HYRTS_F, decoded.rtsVariant());
        assertEquals(EnumSet.of(MethodChangeType.ADDED_INSTANCE_METHOD,
                MethodChangeType.DELETED_INSTANCE_METHOD), decoded.hybridLevel());
        assertEquals(original.traceRTInfo(), decoded.traceRTInfo());
        assertTrue(decoded.traceLib());
        assertTrue(decoded.debug());
        assertEquals(original.includePatterns(), decoded.includePatterns());
        assertEquals(original.excludePatterns(), decoded.excludePatterns());
    }

    @Test
    void escapesValuesContainingCommaAndEquals() {
        Path weirdStateDir = Paths.get("target", "weird=dir,with,commas");
        HyRtsConfig original = HyRtsConfig.builder()
                .stateDirectory(weirdStateDir)
                .build();

        String encoded = AgentArgs.encode(original);
        HyRtsConfig decoded = AgentArgs.decode(encoded);

        assertEquals(weirdStateDir, decoded.stateDirectory());
    }

    @Test
    void decodeRejectsUnknownKey() {
        assertThrows(HyRtsException.class, () -> AgentArgs.decode("bogusKey=value"));
    }

    @Test
    void decodeRejectsMissingRequiredKey() {
        assertThrows(HyRtsException.class, () -> AgentArgs.decode("rts=NONE"));
    }

    @Test
    void decodeRejectsUnrecognizedHybridLevelLetter() {
        HyRtsConfig valid = HyRtsConfig.builder().stateDirectory(Paths.get("target")).build();
        String encoded = AgentArgs.encode(valid).replace("hybridLevel=", "hybridLevel=z");

        assertThrows(HyRtsException.class, () -> AgentArgs.decode(encoded));
    }
}
