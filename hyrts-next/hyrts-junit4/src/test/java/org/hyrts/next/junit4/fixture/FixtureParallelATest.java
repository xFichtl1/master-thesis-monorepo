/*
 * One of a pair of fixtures run concurrently via ParallelComputer.classes() to prove parallel-in-JVM
 * class windows do not cross-attribute coverage. @BeforeClass and the @Test both emit A-only probes;
 * arrive() holds until B's window is also open, so if boundary tracking thrashed these probes would
 * leak into B (or be lost). All probing goes through Tracer directly - this is a unit test, no agent.
 */
package org.hyrts.next.junit4.fixture;

import org.hyrts.next.agent.rt.Tracer;
import org.junit.BeforeClass;
import org.junit.Test;

public class FixtureParallelATest {

    public static final String MARKER_BEFORE_CLASS = "com.example.parallel.A.beforeClass";
    public static final String MARKER_TEST = "com.example.parallel.A.test";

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
