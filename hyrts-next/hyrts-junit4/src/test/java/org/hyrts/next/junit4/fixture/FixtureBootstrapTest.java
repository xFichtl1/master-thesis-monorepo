package org.hyrts.next.junit4.fixture;

import org.hyrts.next.agent.rt.Tracer;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * Emits coverage probes at the four points that matter for gap attribution - static init,
 * &#64;BeforeClass, the test method itself and &#64;AfterClass. Only the third has a JUnit 4 listener
 * event around it; the other three are exactly what the pre-step-40a collector dropped.
 * The constants are compile-time constants on purpose, so a caller can name them in assertions
 * without initializing this class and firing its &lt;clinit&gt; outside the JUnit run.
 */
public class FixtureBootstrapTest {

    public static final String TOUCHED_IN_CLINIT = "com.example.TouchedInClinit";
    public static final String TOUCHED_IN_BEFORE_CLASS = "com.example.TouchedInBeforeClass";
    public static final String TOUCHED_IN_TEST = "com.example.TouchedInTest";
    public static final String TOUCHED_IN_AFTER_CLASS = "com.example.TouchedInAfterClass";

    static {
        Tracer.traceClassCov(TOUCHED_IN_CLINIT);
    }

    @BeforeClass
    public static void beforeClass() {
        Tracer.traceClassCov(TOUCHED_IN_BEFORE_CLASS);
    }

    @AfterClass
    public static void afterClass() {
        Tracer.traceClassCov(TOUCHED_IN_AFTER_CLASS);
    }

    @Test
    public void one() {
        Tracer.traceClassCov(TOUCHED_IN_TEST);
    }
}
