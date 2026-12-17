/*
 * The Java agent entry point declared as Premain-Class/Agent-Class in the shaded jar manifest.
 * premain parses AgentArgs, wires the CoverageCollector into Tracer, registers the
 * CoverageTransformer, and installs a shutdown-hook flush. Never terminates the JVM on error.
 */
package org.hyrts.next.agent;

import org.hyrts.next.agent.instrument.ClassFilter;
import org.hyrts.next.agent.instrument.CoverageTransformer;
import org.hyrts.next.agent.instrument.InstrumentationStrategyFactory;
import org.hyrts.next.agent.rt.CoverageDumper;
import org.hyrts.next.agent.rt.FailedTestRecorder;
import org.hyrts.next.agent.rt.InMemoryCoverageCollector;
import org.hyrts.next.agent.rt.TestLifecycleBridge;
import org.hyrts.next.agent.rt.Tracer;
import org.hyrts.next.core.config.AgentArgs;
import org.hyrts.next.core.config.ExecutionMode;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.store.FailedTestStore;
import org.hyrts.next.core.store.FileCoverageStore;
import org.hyrts.next.core.store.StateDirectory;

import java.lang.instrument.Instrumentation;

public final class HyRtsAgent {

    private HyRtsAgent() {
    }

    public static void premain(String agentArgs, Instrumentation inst) {
        boolean rtsRequested = agentArgs != null && !agentArgs.isEmpty();
        try {
            HyRtsConfig config = rtsRequested ? AgentArgs.decode(agentArgs) : null;

            if (config != null) {
                AgentLogger.setDebug(config.debug());
            }

            Tracer.install(new InMemoryCoverageCollector());

            if (config == null || config.executionMode() != ExecutionMode.OFFLINE) {
                ClassFilter classFilter = new ClassFilter(config);
                inst.addTransformer(new CoverageTransformer(classFilter,
                        InstrumentationStrategyFactory.create(config, classFilter)));
            }

            if (config != null) {
                StateDirectory stateDirectory = new StateDirectory(config.stateDirectory());
                CoverageDumper.install(new FileCoverageStore(stateDirectory), config.coverageLevel(),
                        config.traceRTInfo());
                FailedTestRecorder.install(new FailedTestStore(stateDirectory));
                // Safety net for abnormal exits
                Runtime.getRuntime().addShutdownHook(
                        new Thread(TestLifecycleBridge::sessionFinished, "hyrts-coverage-flush"));
            }
        } catch (Throwable t) {
            if (rtsRequested) {
                AgentLogger.warn("failed to initialize with agent arguments '" + agentArgs + "'", t);
                throw new IllegalStateException("HyRTS agent failed to start; failing the build rather"
                        + " than running tests without coverage, which would corrupt the RTS baseline."
                        + " Remove the -javaagent argument (or hyrts:prepare-agent) to run without RTS.", t);
            }
            AgentLogger.warn("failed to initialize, tests will run uninstrumented", t);
        }
    }
}
