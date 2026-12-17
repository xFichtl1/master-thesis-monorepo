/*
 * A test-only rendezvous so two parallel-run fixture classes are provably inside their test-class
 * windows AT THE SAME TIME. Each fixture calls arrive() from its @Test body; with a 2-party barrier
 * installed, neither proceeds to emit its coverage probe until both have started, which is exactly
 * the interleaving that thrashed the pre-4.13 single-field HyRtsRunListener. The barrier is optional
 * (null = no-op) so the fixtures stay runnable on their own.
 */
package org.hyrts.next.junit4.fixture;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

public final class ParallelRendezvous {

    /** Installed by the test before a parallel run, cleared afterwards. */
    public static volatile CyclicBarrier barrier;

    private ParallelRendezvous() {
    }

    public static void arrive() {
        CyclicBarrier b = barrier;
        if (b == null) {
            return;
        }
        try {
            b.await(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("parallel rendezvous failed - classes did not overlap", e);
        }
    }
}
