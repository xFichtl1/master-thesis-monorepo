/*
 * Maps CoverageLevel to its InstrumentationStrategy implementation and rejects unsupported
 * combinations up front.
 */
package org.hyrts.next.agent.instrument;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.util.HyRtsException;

public final class InstrumentationStrategyFactory {

    private InstrumentationStrategyFactory() {
    }

    /**
     * @param config may be null (no agent args): defaults to METH with traceRTInfo off
     */
    public static InstrumentationStrategy create(HyRtsConfig config, ClassFilter classFilter) {
        CoverageLevel level = config == null ? CoverageLevel.METH : config.coverageLevel();
        return create(level, classFilter, config != null && config.traceRTInfo());
    }

    public static InstrumentationStrategy create(CoverageLevel level, ClassFilter classFilter) {
        return create(level, classFilter, false);
    }

    public static InstrumentationStrategy create(CoverageLevel level, ClassFilter classFilter,
                                                  boolean traceRTInfo) {
        switch (level) {
            case CLASS:
                return next -> new ClassCovInstrumenter(next, classFilter);
            case METH:
                return next -> new MethodCovInstrumenter(next, classFilter, traceRTInfo);
            case BLOCK:
                return next -> new BlockCovInstrumenter(next, classFilter, traceRTInfo);
            default:
                throw new HyRtsException(HyRtsException.Category.CONFIG, "coverage level " + level
                        + " is not implemented yet. Supported levels are CLASS, METH and BLOCK!");
        }
    }
}
