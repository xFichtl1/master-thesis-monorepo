/*
 * Loads/saves the class-checksum snapshot (Map<className, ClassSummary>) of a version.
 * Format-versioned so the binary layout can evolve without silent misreads.
 */
package org.hyrts.next.core.store;

import org.hyrts.next.core.checksum.ClassSummary;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

public interface ChecksumStore {

    /** Empty means "no baseline exists" (first run, or the stored file was unreadable). */
    Optional<Map<String, ClassSummary>> load() throws IOException;

    /** Immediate commit - no pending area involved. */
    void save(Map<String, ClassSummary> snapshot) throws IOException;

    /** Writes {@code snapshot} to the pending area only. */
    void stagePending(Map<String, ClassSummary> snapshot) throws IOException;

    /**
     * Atomically promotes the pending snapshot (if any) to the committed baseline.
     *
     * @return {@code true} if a pending snapshot existed and was committed; {@code false} if
     *         there was nothing staged.
     */
    boolean commitPending() throws IOException;

    /** Discards any pending snapshot without touching the committed baseline. */
    void discardPending() throws IOException;
}
