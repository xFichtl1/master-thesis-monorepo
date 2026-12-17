package org.hyrts.next.maven;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AbstractHyRtsMojoTest {

    @Test
    void quotesAnArgumentContainingASpaceAndLeavesOthersAlone() {
        assertEquals("\"-javaagent:/a b/agent.jar=stateDir=/x\"",
                AbstractHyRtsMojo.quoteIfNeeded("-javaagent:/a b/agent.jar=stateDir=/x"));
        assertEquals("-javaagent:/ab/agent.jar", AbstractHyRtsMojo.quoteIfNeeded("-javaagent:/ab/agent.jar"));
    }
}
