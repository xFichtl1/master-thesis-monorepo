/*
 * HyRTSb refinement:
 * for a method whose body changed, decide WHICH of its basic blocks changed, so a test that
 * covered only unchanged blocks of that method is not selected. Consumes the per-method
 * fingerprints BlockChecksummer stored in the snapshot.
 */
package org.hyrts.next.core.diff;

import org.hyrts.next.core.checksum.MethodChecksum;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public final class BlockLevelDiff {

    /**
     * Which blocks of one changed method differ. {@link #refined()} false means "could not localize
     * it" - the caller must then treat the whole method as changed, i.e. emit no block entries.
     */
    public static final class Result {

        private static final Result WHOLE_METHOD = new Result(false, Collections.<Integer>emptySet());

        private final boolean refined;
        private final Set<Integer> changedBlockIds;

        private Result(boolean refined, Set<Integer> changedBlockIds) {
            this.refined = refined;
            this.changedBlockIds = changedBlockIds;
        }

        public boolean refined() {
            return refined;
        }

        /** Ids in the OLD version's block space - the space stored coverage was collected in. */
        public Set<Integer> changedBlockIds() {
            return changedBlockIds;
        }
    }

    private BlockLevelDiff() {
    }

    /**
     * @param oldChecksum the baseline's checksum for this method, whose block ids the stored
     *                    coverage uses
     */
    public static Result diff(MethodChecksum oldChecksum, MethodChecksum newChecksum) {
        long[] oldBlocks = oldChecksum.blockChecksums();
        long[] newBlocks = newChecksum.blockChecksums();
        // No fingerprints on either side (a pre-BLOCK baseline, an abstract method that gained a
        // body, a method the block pass and the canonical pass disagree about), or a different
        // number of blocks, which means the ids no longer correspond at all.
        if (oldBlocks.length == 0 || newBlocks.length == 0 || oldBlocks.length != newBlocks.length) {
            return Result.WHOLE_METHOD;
        }
        Set<Integer> changed = new LinkedHashSet<>();
        for (int id = 0; id < oldBlocks.length; id++) {
            if (oldBlocks[id] != newBlocks[id]) {
                changed.add(id);
            }
        }
        // The method's checksum differs (the caller only asks about CHANGED methods)
        if (changed.isEmpty()) {
            return Result.WHOLE_METHOD;
        }
        return new Result(true, Collections.unmodifiableSet(changed));
    }
}
