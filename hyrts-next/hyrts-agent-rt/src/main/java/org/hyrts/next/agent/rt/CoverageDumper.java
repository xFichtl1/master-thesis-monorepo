/*
 * Writes the collector's per-test-class snapshot through core's CoverageStore at each
 * test-class boundary, resolving ids to names via ClassRegistry. A shutdown-hook fallback
 * flushes the final test class and abnormal terminations.
 */
package org.hyrts.next.agent.rt;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.model.TestCoverage;
import org.hyrts.next.core.store.CoverageStore;

import java.io.IOException;

public final class CoverageDumper {

    private static volatile CoverageStore store;
    /** Stamped onto every record written, so selection reads the provenance instead of assuming it. */
    private static volatile CoverageLevel collectedAt = CoverageLevel.CLASS;
    private static volatile boolean traceRTInfo;

    private CoverageDumper() {
    }

    /** Installs with unknown provenance (CLASS, no receiver types) */
    public static void install(CoverageStore installed) {
        install(installed, CoverageLevel.CLASS, false);
    }

    public static void install(CoverageStore installed, CoverageLevel level, boolean rtInfo) {
        collectedAt = level;
        traceRTInfo = rtInfo;
        store = installed;
    }

    public static void uninstall() {
        store = null;
        collectedAt = CoverageLevel.CLASS;
        traceRTInfo = false;
    }

    public static void dump(String testClassName, CoverageSnapshot snapshot) {
        CoverageStore s = store;
        if (s == null) {
            return;
        }
        try {
            s.writePending(new TestCoverage(testClassName, snapshot.classes(), snapshot.methods(),
                    snapshot.blocks(), collectedAt, traceRTInfo));
        } catch (IOException e) {
            System.err.println("[HyRTS] failed to persist coverage for " + testClassName + ": " + e);
        }
    }
}
