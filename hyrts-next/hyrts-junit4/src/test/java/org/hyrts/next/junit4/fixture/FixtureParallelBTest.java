/*
 * The B half of the parallel cross-attribution fixture pair - see FixtureParallelATest.
 */
package org.hyrts.next.junit4.fixture;

import org.hyrts.next.agent.rt.Tracer;
import org.junit.BeforeClass;
import org.junit.Test;

public class FixtureParallelBTest {

    public static final String MARKER_BEFORE_CLASS = "com.example.parallel.B.beforeClass";
    public static final String MARKER_TEST = "com.example.parallel.B.test";

    @BeforeClass
    public static void beforeClass() {
        Tracer.traceClassCov(MARKER_BEFORE_CLASS);
    }

    @Test
    public void one() {
        ParallelRendezvous.arrive();
        Tracer.traceClassCov(MARKER_TEST);
    }
}
