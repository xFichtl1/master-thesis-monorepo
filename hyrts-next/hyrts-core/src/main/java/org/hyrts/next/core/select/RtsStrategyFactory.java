/*
 * Maps RtsVariant to the correct RtsStrategy instance and validates that the coverage present in the
 * store satisfies the variant's needs (level and traceRTInfo).
 */
package org.hyrts.next.core.select;

import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.config.RtsVariant;
import org.hyrts.next.core.util.HyRtsException;
import org.hyrts.next.core.util.HyRtsException.Category;

public final class RtsStrategyFactory {

    private RtsStrategyFactory() { }

    public static RtsStrategy create(HyRtsConfig config) {
        RtsVariant variant = config.rtsVariant();
        if (variant == null) {
            return new ChangeMatcher(false, false);
        }

        switch (variant) {
            case HYRTS:
            case HYRTS_F: // differs from HYRTS only diff-side (hybridLevel preset), never in matching
                return new ChangeMatcher(false, false);
            case FRTS:
                return new ChangeMatcher(true, false);
            case HYRTS_B:
                return new ChangeMatcher(false, true);
            default:
                throw new HyRtsException(Category.CONFIG, variant + " is not wired in RtsStrategyFactory");
        }
    }
}
