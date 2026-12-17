/*
 * One test class's recorded dependencies from the prior run:
 * which classes it loaded/touched (file-level dependency) and
 * which methods it actually invoked (method-level dependency).
 */
package org.hyrts.next.core.model;

import org.hyrts.next.core.config.CoverageLevel;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public final class TestCoverage {

    private final String testClassName;
    private final Set<String> coveredClasses;
    private final Set<MethodKey> coveredMethods;
    private final Set<BlockKey> coveredBlocks;
    private final CoverageLevel collectedAt;
    private final boolean traceRTInfo;

    /** When agent-rt was not loaded. */
    public TestCoverage(String testClassName, Set<String> coveredClasses, Set<MethodKey> coveredMethods) {
        this(testClassName, coveredClasses, coveredMethods,
                coveredMethods.isEmpty() ? CoverageLevel.CLASS : CoverageLevel.METH, false);
    }

    /** A record with no block data. */
    public TestCoverage(String testClassName, Set<String> coveredClasses, Set<MethodKey> coveredMethods,
                         CoverageLevel collectedAt, boolean traceRTInfo) {
        this(testClassName, coveredClasses, coveredMethods, Collections.<BlockKey>emptySet(),
                collectedAt, traceRTInfo);
    }

    public TestCoverage(String testClassName, Set<String> coveredClasses, Set<MethodKey> coveredMethods,
                         Set<BlockKey> coveredBlocks, CoverageLevel collectedAt, boolean traceRTInfo) {
        this.testClassName = testClassName;
        this.coveredClasses = readOnly(coveredClasses);
        this.coveredMethods = readOnly(coveredMethods);
        this.coveredBlocks = readOnly(coveredBlocks);
        this.collectedAt = collectedAt;
        this.traceRTInfo = traceRTInfo;
    }

    public String testClassName() {
        return testClassName;
    }

    /** Dotted class names this test depends on, for file-level (AF/DF/CH/CF) matching. */
    public Set<String> coveredClasses() {
        return coveredClasses;
    }

    /**
     * Methods this test actually invoked, for method-level (AIM/DIM/LC) matching.
     */
    public Set<MethodKey> coveredMethods() {
        return coveredMethods;
    }

    /**
     * Basic blocks this test actually executed, for HyRTSb.
     */
    public Set<BlockKey> coveredBlocks() {
        return coveredBlocks;
    }

    public CoverageLevel collectedAt() {
        return collectedAt;
    }

    /**
     * Whether receiver-type entries are present. A strategy must not switch to receiver-keyed LC
     * matching for a record collected without them. There would be nothing to match and every
     * lookup change would be silently missed, which is unsafe.
     */
    public boolean traceRTInfo() {
        return traceRTInfo;
    }

    /** Returns an unmodifiable set containing the elements of the given set */
    private static <T> Set<T> readOnly(Set<T> set) {
        return set instanceof CompactSet ? set : Collections.unmodifiableSet(new LinkedHashSet<>(set));
    }
}
