/* Reads/writes per-test-class coverage (TestCoverage) records. */
package org.hyrts.next.core.store;

import org.hyrts.next.core.model.TestCoverage;

import java.io.IOException;
import java.util.Map;
import java.util.Set;

public interface CoverageStore {

    /** All persisted per-test coverage. Empty map if none has been written yet. */
    Map<String, TestCoverage> loadAll();

    /**
     * Persists (or overwrites) one test class's coverage record DIRECTLY into the committed store.
     */
    void write(TestCoverage coverage) throws IOException;

    /**
     * Writes one test class's coverage into the PENDING area only.
     */
    void writePending(TestCoverage coverage) throws IOException;

    /**
     * Merges every pending coverage record onto its committed counterpart, then clears the pending
     * area. This is a per-test merge, because only the test classes that actually ran produced fresh
     * pending records.
     *
     * @return the number of test-class records promoted; {@code 0} if nothing was staged (a safe
     *         no-op, e.g. the test run collected no coverage).
     */
    int commitPending() throws IOException;

    /** Discards the pending coverage area without touching committed coverage. */
    void discardPending() throws IOException;

    /** Deletes stored records for any test class not in {@code knownTests}. */
    void removeObsolete(Set<String> knownTests) throws IOException;
}
