/*
 * The shape of commons-lang's ReflectionToStringBuilderConcurrencyTest: every @Test method is
 * @Ignore'd, so JUnit fires testIgnored and never testStarted. Before step 47 the listener saw no
 * event for this class at all, so it never got a coverage record and HybridRts called it a new test
 * on every build forever (A/B item 5(b)).
 */
package org.hyrts.next.junit4.fixture;

import org.junit.Ignore;
import org.junit.Test;

public class FixtureAllIgnoredTest {

    @Test
    @Ignore
    public void ignoredOne() {
        throw new AssertionError("must never run");
    }

    @Test
    @Ignore
    public void ignoredTwo() {
        throw new AssertionError("must never run");
    }
}
