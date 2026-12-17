/*
 * Interface for test selection: given the ChangeSet, the old per-test coverage read
 * from CoverageStore, and the config, produce a SelectionResult. One implementation per RTS
 * variant.
 */
package org.hyrts.next.core.select;

import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.model.ChangeSet;
import org.hyrts.next.core.model.TestCoverage;

import java.util.Map;
import java.util.Set;

public interface RtsStrategy {

    SelectionResult select(ChangeSet changeSet, Map<String, TestCoverage> testCoverage,
                            Set<String> currentTestClasses, Set<String> failedTests, HyRtsConfig config);
}
