/* The run-side half of the failed-test-stays-always-selected feature. */
package org.hyrts.next.agent.rt;

import org.hyrts.next.core.store.FailedTestStore;

import java.io.IOException;

public final class FailedTestRecorder {

    private static volatile FailedTestStore store;

    private FailedTestRecorder() {
    }

    public static void install(FailedTestStore installed) {
        store = installed;
    }

    public static void uninstall() {
        store = null;
    }

    public static synchronized void record(String testClassName, boolean passed) {
        FailedTestStore s = store;
        if (s == null) {
            return;
        }
        try {
            s.update(testClassName, passed);
        } catch (IOException e) {
            System.err.println("[HyRTS] failed to record test outcome for " + testClassName + ": " + e);
        }
    }
}
