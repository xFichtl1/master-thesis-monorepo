/*
 * Granularity of dependency/coverage collection:
 * CLASS, METH, BLOCK, BRANCH, STMT
 * CLASS/METH/BLOCK are required by the RTS variants.
 * BRANCH and STMT are reserved legacy values but deliberately unsupported.
 */
package org.hyrts.next.core.config;

public enum CoverageLevel {
    CLASS("class-cov"),
    METH("meth-cov"),
    BLOCK("block-cov"),
    BRANCH("branch-cov"),
    STMT("stmt-cov");

    private final String legacyId;

    CoverageLevel(String legacyId) {
        this.legacyId = legacyId;
    }

    public String legacyId() {
        return legacyId;
    }

    /**
     * Whether data collected at this (finer-or-equal) granularity is enough to satisfy a
     * requirement expressed at {@code required}'s (coarser-or-equal) granularity. Ordered
     * coarsest-to-finest by declaration order: CLASS < METH < BLOCK < BRANCH < STMT.
     */
    public boolean satisfies(CoverageLevel required) {
        return this.ordinal() >= required.ordinal();
    }
}
