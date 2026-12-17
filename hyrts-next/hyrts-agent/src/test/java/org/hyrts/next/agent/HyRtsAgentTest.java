package org.hyrts.next.agent;

import org.hyrts.next.agent.rt.CoverageDumper;
import org.hyrts.next.agent.rt.Tracer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class HyRtsAgentTest {

    private final Instrumentation instrumentation = (Instrumentation) Proxy.newProxyInstance(
            Instrumentation.class.getClassLoader(), new Class<?>[]{Instrumentation.class},
            (proxy, method, args) -> null);

    @AfterEach
    public void uninstall() {
        Tracer.uninstall();
        CoverageDumper.uninstall();
    }

    @Test
    public void aBrokenConfigFailsTheRunInsteadOfSilentlyCollectingNothing() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> HyRtsAgent.premain("this=is,not=valid", instrumentation));

        assertTrue(e.getMessage().contains("corrupt the RTS baseline"), e.getMessage());
        assertNotNull(e.getCause(), "the underlying decode failure is preserved");
    }

    @Test
    public void anUnimplementedCoverageLevelFailsTheRunToo() {
        String args = "rts=NONE,covLevel=BRANCH,execMode=ONLINE,hybridLevel=,traceLib=false"
                + ",traceRTInfo=false,debug=false,stateDir=target/hyrts-agent-test,include=,exclude=";

        assertThrows(IllegalStateException.class, () -> HyRtsAgent.premain(args, instrumentation));
    }

    /**
     * No agent arguments means nobody wired prepare-agent => nothing is persisted, so no baseline can
     * go stale and there is nothing to protect by failing.
     */
    @Test
    public void withoutAgentArgumentsTheAgentStillDegradesQuietly() {
        assertDoesNotThrow(() -> HyRtsAgent.premain(null, instrumentation));
        assertDoesNotThrow(() -> HyRtsAgent.premain("", instrumentation));
    }
}
