/*
 * Immutable outcome of selection: selected test classes, excluded test classes, new tests (no
 * prior coverage), and statistics (counts, selection ratio) for reporting.
 */
package org.hyrts.next.core.select;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public final class SelectionResult {

    private final Set<String> selectedTests;
    private final Set<String> excludedTests;
    private final Set<String> newTests;

    private SelectionResult(Set<String> selectedTests, Set<String> excludedTests, Set<String> newTests) {
        this.selectedTests = Collections.unmodifiableSet(new LinkedHashSet<>(selectedTests));
        this.excludedTests = Collections.unmodifiableSet(new LinkedHashSet<>(excludedTests));
        this.newTests = Collections.unmodifiableSet(new LinkedHashSet<>(newTests));
    }

    public static SelectionResult of(Set<String> selectedTests, Set<String> excludedTests, Set<String> newTests) {
        return new SelectionResult(selectedTests, excludedTests, newTests);
    }

    /** Affected known tests plus all new tests. */
    public Set<String> selectedTests() {
        return selectedTests;
    }

    /** Known tests judged unaffected by the current ChangeSet. */
    public Set<String> excludedTests() {
        return excludedTests;
    }

    /** Subset of selectedTests with no prior coverage recorded. */
    public Set<String> newTests() {
        return newTests;
    }

    /** known tests, excluding brand-new ones. */
    public int totalKnownTests() {
        return selectedTests.size() + excludedTests.size() - newTests.size();
    }

    public double selectionRatio() {
        int known = totalKnownTests();
        return known == 0 ? 1.0 : (double) (known - excludedTests.size()) / known;
    }

    public String summary() {
        return "selected=" + selectedTests.size() + " excluded=" + excludedTests.size()
                + " new=" + newTests.size() + " ratio=" + selectionRatio();
    }
}
