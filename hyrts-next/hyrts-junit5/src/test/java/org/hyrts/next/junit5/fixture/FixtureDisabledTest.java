package org.hyrts.next.junit5.fixture;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

@Disabled("fixture: must never run")
public class FixtureDisabledTest {

    @Test
    void one() {
        throw new AssertionError("must never run");
    }
}
