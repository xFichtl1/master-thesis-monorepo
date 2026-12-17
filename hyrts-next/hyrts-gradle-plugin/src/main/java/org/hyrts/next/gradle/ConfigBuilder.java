/*
 * Translates the lazy Property values on HyRtsExtension into a validated HyRtsConfig, the same
 * role AbstractHyRtsMojo.buildConfig() plays on the Maven side. Shared by every task that needs
 * the config at execution time.
 */
package org.hyrts.next.gradle;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.config.ExecutionMode;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.config.RtsVariant;

import java.io.File;
import java.util.Collections;
import java.util.List;

final class ConfigBuilder {

    private ConfigBuilder() {
    }

    static HyRtsConfig buildConfig(HyRtsExtension ext, File stateDir) {
        return buildConfig(ext, stateDir, Collections.emptyList());
    }

    static HyRtsConfig buildConfig(HyRtsExtension ext, File stateDir, List<String> projectRoots) {
        HyRtsConfig.Builder builder = HyRtsConfig.builder()
                .stateDirectory(stateDir.toPath())
                .executionMode(HyRtsConfig.parseEnum("executionMode", ext.getExecutionMode().get(), ExecutionMode.class))
                .traceLib(ext.getTraceLib().get())
                .traceRTInfo(ext.getTraceRTInfo().get())
                .debug(ext.getDebug().get())
                .includePatterns(ext.getIncludes().get())
                .excludePatterns(ext.getExcludes().get())
                .projectRoots(projectRoots);

        if (ext.getRtsVariant().isPresent()) {
            builder.rtsVariant(HyRtsConfig.parseEnum("rtsVariant", ext.getRtsVariant().get(), RtsVariant.class));
        }
        if (ext.getCoverageLevel().isPresent()) {
            builder.coverageLevel(HyRtsConfig.parseEnum("coverageLevel", ext.getCoverageLevel().get(), CoverageLevel.class));
        }

        List<String> hybridLevel = ext.getHybridLevel().get();
        if (!hybridLevel.isEmpty()) {
            builder.hybridLevel(HyRtsConfig.parseHybridLevel(hybridLevel));
        }

        return builder.build();
    }
}
