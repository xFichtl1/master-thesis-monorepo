/*
 * The supported RTS variants from the HyRTS paper:
 * FRTS (file-level only), HYRTS (basic hybrid method+file),
 * HYRTS_F (AIM/DIM transformed to file level; no runtime-type tracing), and
 * HYRTS_B (adds basic-block-level diff for CIM/CSM changes).
 */
package org.hyrts.next.core.config;

import org.hyrts.next.core.model.MethodChangeType;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

public enum RtsVariant {
    FRTS(CoverageLevel.CLASS, EnumSet.complementOf(EnumSet.of(MethodChangeType.LOOKUP_CHANGE))),
    HYRTS(CoverageLevel.METH, Collections.emptySet()),
    HYRTS_F(CoverageLevel.METH, EnumSet.of(
            MethodChangeType.ADDED_INSTANCE_METHOD, MethodChangeType.DELETED_INSTANCE_METHOD)),
    HYRTS_B(CoverageLevel.BLOCK, Collections.emptySet());

    private final CoverageLevel requiredCoverageLevel;
    private final Set<MethodChangeType> defaultHybridLevel;

    RtsVariant(CoverageLevel requiredCoverageLevel, Set<MethodChangeType> defaultHybridLevel) {
        this.requiredCoverageLevel = requiredCoverageLevel;
        this.defaultHybridLevel = defaultHybridLevel;
    }

    public CoverageLevel requiredCoverageLevel() {
        return requiredCoverageLevel;
    }

    public Set<MethodChangeType> defaultHybridLevel() {
        return defaultHybridLevel;
    }
}
