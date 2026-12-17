package org.hyrts.next.junit5.fixture;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

public class FixtureAbortedTest {

    @Test
    void skipped() {
        Assumptions.assumeTrue(false, "deliberately unmet assumption");
    }
}
