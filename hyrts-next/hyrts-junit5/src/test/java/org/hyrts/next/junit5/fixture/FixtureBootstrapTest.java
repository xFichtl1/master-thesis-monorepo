package org.hyrts.next.junit5.fixture;

import org.hyrts.next.agent.rt.Tracer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class FixtureBootstrapTest {

    public static final String TOUCHED_IN_CLINIT = "com.example.TouchedInClinit";
    public static final String TOUCHED_IN_BEFORE_ALL = "com.example.TouchedInBeforeAll";
    public static final String TOUCHED_IN_TEST = "com.example.TouchedInTest";
    public static final String TOUCHED_IN_AFTER_ALL = "com.example.TouchedInAfterAll";

    static {
        Tracer.traceClassCov(TOUCHED_IN_CLINIT);
    }

    @BeforeAll
    static void beforeAll() {
        Tracer.traceClassCov(TOUCHED_IN_BEFORE_ALL);
    }

    @AfterAll
    static void afterAll() {
        Tracer.traceClassCov(TOUCHED_IN_AFTER_ALL);
    }

    @Test
    void one() {
        Tracer.traceClassCov(TOUCHED_IN_TEST);
    }
}
