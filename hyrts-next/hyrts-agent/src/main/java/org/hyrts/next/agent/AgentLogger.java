/* Minimal java.util.logging-backed logger for agent-side messages. */
package org.hyrts.next.agent;

import java.util.logging.Level;
import java.util.logging.Logger;

public final class AgentLogger {

    private static final Logger LOG = Logger.getLogger("org.hyrts.next.agent");
    private static volatile boolean debug = Boolean.getBoolean("hyrts.agent.debug");

    private AgentLogger() {
    }

    public static void setDebug(boolean debug) {
        AgentLogger.debug = debug;
    }

    public static void warn(String message) {
        LOG.log(Level.WARNING, "[HyRTS] " + message);
    }

    public static void warn(String message, Throwable cause) {
        LOG.log(Level.WARNING, "[HyRTS] " + message, cause);
    }

    public static void debug(String message) {
        if (debug) {
            LOG.log(Level.INFO, "[HyRTS] " + message);
        }
    }
}
