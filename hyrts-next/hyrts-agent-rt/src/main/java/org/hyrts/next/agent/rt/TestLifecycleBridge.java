/*
 * Static bridge invoked by the hyrts-junit4/hyrts-junit5 listener modules:
 * testClassStarted(name), testClassFinished(name), sessionFinished()
 * Forwards to the collector and triggers per-test dumps via CoverageDumper.
 */
package org.hyrts.next.agent.rt;

import java.util.Collections;
import java.util.Map;

public final class TestLifecycleBridge {

    private TestLifecycleBridge() {
    }

    public static void testClassStarted(String testClassName) {
        CoverageCollector collector = Tracer.installed();
        if (collector != null) {
            collector.testClassStarted(testClassName);
        }
    }

    public static CoverageSnapshot testClassFinished(String testClassName) {
        return testClassFinished(testClassName, true);
    }

    /** A failed class is added to the red-test list, a passed one removed from it */
    public static CoverageSnapshot testClassFinished(String testClassName, boolean passed) {
        CoverageCollector collector = Tracer.installed();
        CoverageSnapshot covered = collector != null
                ? collector.testClassFinished(testClassName)
                : CoverageSnapshot.empty();
        CoverageDumper.dump(testClassName, covered);
        FailedTestRecorder.record(testClassName, passed);
        return covered;
    }

    /**
     * Shutdown-hook flush:
     * drains every test class that started but never finished and dumps each through CoverageDumper
     * by name. On a normal run the listeners have already finished every class, so this drains nothing.
     * On an abnormal exit (System.exit in a test, a fatal error, a SIGTERM) it persists the still-open
     * class's coverage, which the boundary events never got to. Runs on the shutdown thread, so it must
     * NOT touch the collector's ThreadLocals.
     */
    public static Map<String, CoverageSnapshot> sessionFinished() {
        CoverageCollector collector = Tracer.installed();
        if (collector == null) {
            return Collections.emptyMap();
        }
        Map<String, CoverageSnapshot> dangling = collector.sessionFinished();
        for (Map.Entry<String, CoverageSnapshot> entry : dangling.entrySet()) {
            CoverageDumper.dump(entry.getKey(), entry.getValue());
            FailedTestRecorder.record(entry.getKey(), false);
        }
        return dangling;
    }
}
