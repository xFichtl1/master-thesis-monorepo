/*
 * Instance interface owning all mutable runtime coverage state. Receives probe events from
 * Tracer and test-boundary events from TestLifecycleBridge. Can snapshot-and-reset per test
 * class.
 */
package org.hyrts.next.agent.rt;

import java.util.Map;

public interface CoverageCollector {

    /** Records that {@code className} was touched by whichever test is currently active. */
    void classCovered(String className);

    /**
     * Records that the method identified by the canonical key {@code pkg.Owner#name(desc)} was
     * entered by whichever test is currently active.
     */
    void methodCovered(String methodKey);

    /**
     * Records that the basic block identified by the canonical key {@code pkg.Owner#name(desc)@id}
     * was executed by whichever test is currently active.
     */
    void blockCovered(String blockKey);

    /** Marks {@code testClassName} as the active test on the calling thread. */
    void testClassStarted(String testClassName);

    /** Clears the active test and returns what it covered (possibly empty). */
    CoverageSnapshot testClassFinished(String testClassName);

    /**
     * Drains EVERY test class that started but never finished (crash/unbalanced-events fallback) and
     * returns each keyed by name, so a caller can persist them by name. Unlike the per-thread
     * boundary events, this reads only shared state, so it is safe to call from a JVM shutdown-hook
     * thread - which is what {@link TestLifecycleBridge#sessionFinished()} does. Empty when nothing was
     * left open.
     */
    Map<String, CoverageSnapshot> sessionFinished();
}
