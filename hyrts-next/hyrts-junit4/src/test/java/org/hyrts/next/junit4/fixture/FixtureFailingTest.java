package org.hyrts.next.junit4.fixture;

import org.junit.Test;

import static org.junit.Assert.fail;

public class FixtureFailingTest {

    @Test
    public void alwaysFails() {
        fail("deliberate failure for HyRtsRunListener red-test tracking");
    }
}
