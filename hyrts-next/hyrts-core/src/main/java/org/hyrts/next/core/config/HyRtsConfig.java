/*
 * Config for all user-facing HyRTS option:
 * RTS variant, hybrid level, coverage level, execution mode, traceLib, traceRTInfo,
 * state directory location, and include/exclude patterns.
 * Built once via a nested Builder.
 */
package org.hyrts.next.core.config;

import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.util.HyRtsException;
import org.hyrts.next.core.util.HyRtsException.Category;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class HyRtsConfig {

    private final RtsVariant rtsVariant;
    private final CoverageLevel coverageLevel;
    private final ExecutionMode executionMode;
    private final Set<MethodChangeType> hybridLevel;
    private final boolean traceLib;
    private final boolean traceRTInfo;
    private final boolean debug;
    private final Path stateDirectory;
    private final List<String> includePatterns;
    private final List<String> excludePatterns;
    private final List<String> projectRoots;

    private HyRtsConfig(Builder builder, Set<MethodChangeType> hybridLevel, boolean traceRTInfo,
                        CoverageLevel coverageLevel) {
        this.rtsVariant = builder.rtsVariant;
        this.coverageLevel = coverageLevel;
        this.executionMode = builder.executionMode;
        this.hybridLevel = Collections.unmodifiableSet(hybridLevel);
        this.traceLib = builder.traceLib;
        this.traceRTInfo = traceRTInfo;
        this.debug = builder.debug;
        this.stateDirectory = builder.stateDirectory;
        this.includePatterns = unmodifiableCopy(builder.includePatterns);
        this.excludePatterns = unmodifiableCopy(builder.excludePatterns);
        this.projectRoots = unmodifiableCopy(builder.projectRoots);
    }

    private static List<String> unmodifiableCopy(List<String> patterns) {
        return Collections.unmodifiableList(new ArrayList<>(patterns));
    }

    /** {@code null} means RTS is disabled => the build-tool layer must run every test */
    public RtsVariant rtsVariant() {
        return rtsVariant;
    }

    public CoverageLevel coverageLevel() {
        return coverageLevel;
    }

    public ExecutionMode executionMode() {
        return executionMode;
    }

    public Set<MethodChangeType> hybridLevel() {
        return hybridLevel;
    }

    public boolean traceLib() {
        return traceLib;
    }

    public boolean traceRTInfo() {
        return traceRTInfo;
    }

    public boolean debug() {
        return debug;
    }

    public Path stateDirectory() {
        return stateDirectory;
    }

    public List<String> includePatterns() {
        return includePatterns;
    }

    public List<String> excludePatterns() {
        return excludePatterns;
    }

    public List<String> projectRoots() {
        return projectRoots;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static <E extends Enum<E>> E parseEnum(String parameterName, String value, Class<E> type) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new HyRtsException(Category.CONFIG, "invalid value for " + parameterName + ": " + value, e);
        }
    }

    public static Set<MethodChangeType> parseHybridLevel(List<String> names) {
        Set<MethodChangeType> result = EnumSet.noneOf(MethodChangeType.class);
        for (String name : names) {
            result.add(parseEnum("hybridLevel", name, MethodChangeType.class));
        }
        return result;
    }

    public static final class Builder {
        private RtsVariant rtsVariant;
        /** {@code null} = unset, so build() can derive it from rtsVariant */
        private CoverageLevel coverageLevel;
        private ExecutionMode executionMode = ExecutionMode.ONLINE;
        private Set<MethodChangeType> hybridLevel;
        private boolean traceLib = false;
        private boolean traceRTInfo = true;
        private boolean debug = false;
        private Path stateDirectory;
        private List<String> includePatterns = Collections.emptyList();
        private List<String> excludePatterns = Collections.emptyList();
        private List<String> projectRoots = Collections.emptyList();

        private Builder() {
        }

        public Builder rtsVariant(RtsVariant rtsVariant) {
            this.rtsVariant = rtsVariant;
            return this;
        }

        public Builder coverageLevel(CoverageLevel coverageLevel) {
            this.coverageLevel = Objects.requireNonNull(coverageLevel, "coverageLevel");
            return this;
        }

        public Builder executionMode(ExecutionMode executionMode) {
            this.executionMode = Objects.requireNonNull(executionMode, "executionMode");
            return this;
        }

        public Builder hybridLevel(Set<MethodChangeType> hybridLevel) {
            this.hybridLevel = new LinkedHashSet<>(hybridLevel);
            return this;
        }

        public Builder traceLib(boolean traceLib) {
            this.traceLib = traceLib;
            return this;
        }

        public Builder traceRTInfo(boolean traceRTInfo) {
            this.traceRTInfo = traceRTInfo;
            return this;
        }

        public Builder debug(boolean debug) {
            this.debug = debug;
            return this;
        }

        public Builder stateDirectory(Path stateDirectory) {
            this.stateDirectory = stateDirectory;
            return this;
        }

        public Builder includePatterns(List<String> includePatterns) {
            this.includePatterns = new ArrayList<>(includePatterns);
            return this;
        }

        public Builder excludePatterns(List<String> excludePatterns) {
            this.excludePatterns = new ArrayList<>(excludePatterns);
            return this;
        }

        public Builder projectRoots(List<String> projectRoots) {
            this.projectRoots = new ArrayList<>(projectRoots);
            return this;
        }

        public HyRtsConfig build() {
            if (stateDirectory == null) {
                throw new HyRtsException(Category.CONFIG, "stateDirectory is required");
            }

            Set<MethodChangeType> effectiveHybridLevel = hybridLevel != null
                    ? hybridLevel
                    : (rtsVariant != null ? rtsVariant.defaultHybridLevel() : Collections.emptySet());

            // Unset coverageLevel takes the variant's requirement
            CoverageLevel effectiveCoverageLevel = coverageLevel != null
                    ? coverageLevel
                    : (rtsVariant != null ? rtsVariant.requiredCoverageLevel() : CoverageLevel.METH);

            if (rtsVariant != null && !effectiveCoverageLevel.satisfies(rtsVariant.requiredCoverageLevel())) {
                throw new HyRtsException(Category.CONFIG, rtsVariant
                        + " requires coverage level " + rtsVariant.requiredCoverageLevel()
                        + " or finer, but got " + effectiveCoverageLevel);
            }

            boolean effectiveTraceRTInfo = traceRTInfo;
            if (effectiveHybridLevel.contains(MethodChangeType.ADDED_INSTANCE_METHOD)
                    && effectiveHybridLevel.contains(MethodChangeType.DELETED_INSTANCE_METHOD)) {
                // Both AIM and DIM already transformed to file level: no instance method
                // survives to need runtime-type-refined lookup-change tracing.
                effectiveTraceRTInfo = false;
            }

            Set<MethodChangeType> hybridLevelCopy = EnumSet.noneOf(MethodChangeType.class);
            hybridLevelCopy.addAll(effectiveHybridLevel);

            return new HyRtsConfig(this, hybridLevelCopy, effectiveTraceRTInfo, effectiveCoverageLevel);
        }
    }
}
