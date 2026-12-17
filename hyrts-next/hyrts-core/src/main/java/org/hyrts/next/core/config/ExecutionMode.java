/*
 * ONLINE collects fresh coverage while running the selected tests (AEC).
 * OFFLINE (legacy 'execOnly') runs the selected tests without collection so coverage can be gathered in a
 * separate dedicated run (AE).
 */
package org.hyrts.next.core.config;

public enum ExecutionMode {
    /** AEC: run selected tests and collect fresh coverage in the same pass. */
    ONLINE,
    /** AE: run selected tests without instrumentation/collection. */
    OFFLINE
}
