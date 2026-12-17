package org.hyrts.next.junit5.fixture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named = "hyrts.fixture.never", matches = "set")
public class FixtureConditionallySkippedTest {

    @Test
    void one() {
        throw new AssertionError("must never run");
    }
}
