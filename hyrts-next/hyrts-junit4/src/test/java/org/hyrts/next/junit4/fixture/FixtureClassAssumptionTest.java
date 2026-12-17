/* An unmet assumption in @BeforeClass: JUnit 4 skips the whole class. */
package org.hyrts.next.junit4.fixture;

import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

public class FixtureClassAssumptionTest {

    @BeforeClass
    public static void gate() {
        Assume.assumeTrue("deliberately unmet class-level assumption", false);
    }

    @Test
    public void one() {
        throw new AssertionError("must never run");
    }
}
