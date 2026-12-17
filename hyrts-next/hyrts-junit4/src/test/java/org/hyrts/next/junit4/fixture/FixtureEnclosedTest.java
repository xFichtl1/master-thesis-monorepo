package org.hyrts.next.junit4.fixture;

import org.hyrts.next.agent.rt.Tracer;
import org.junit.Test;
import org.junit.experimental.runners.Enclosed;
import org.junit.runner.RunWith;

import static org.junit.Assert.fail;

/** Enclosed members run as their own class suites inside this one; their coverage is this class's. */
@RunWith(Enclosed.class)
public class FixtureEnclosedTest {

    public static final String TOUCHED_IN_MEMBER = "com.example.TouchedInEnclosedMember";

    public static class Member {
        @Test
        public void touches() {
            Tracer.traceClassCov(TOUCHED_IN_MEMBER);
        }
    }

    public static class FailingMember {
        @Test
        public void fails() {
            fail("deliberate failure inside an Enclosed member");
        }
    }
}
