package org.hyrts.next.junit5.fixture;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class FixtureClassAbortedTest {

    @BeforeAll
    static void gate() {
        Assumptions.assumeTrue(false, "deliberately unmet class-level assumption");
    }

    @Test
    void one() {
        throw new AssertionError("must never run");
    }
}
