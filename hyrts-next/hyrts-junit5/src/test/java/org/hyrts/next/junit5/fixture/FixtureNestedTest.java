package org.hyrts.next.junit5.fixture;

import org.hyrts.next.agent.rt.Tracer;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

public class FixtureNestedTest {

    public static final String TOUCHED_IN_OUTER = "com.example.TouchedInOuter";
    public static final String TOUCHED_IN_INNER = "com.example.TouchedInInner";
    public static final String TOUCHED_IN_DEEPER = "com.example.TouchedInDeeper";

    @Test
    void outer() {
        Tracer.traceClassCov(TOUCHED_IN_OUTER);
    }

    @Nested
    class Inner {

        @Test
        void inner() {
            Tracer.traceClassCov(TOUCHED_IN_INNER);
        }

        @Nested
        class Deeper {

            @Test
            void deeper() {
                Tracer.traceClassCov(TOUCHED_IN_DEEPER);
            }
        }
    }
}
