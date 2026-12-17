package org.hyrts.next.junit5.fixture;

import org.junit.jupiter.api.Test;

public class FixtureFailingTest {

    @Test
    void passes() {
    }

    @Test
    void fails() {
        throw new AssertionError("deliberate failure");
    }
}
