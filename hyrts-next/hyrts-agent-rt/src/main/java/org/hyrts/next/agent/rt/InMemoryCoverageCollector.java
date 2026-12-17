/*
 * Default CoverageCollector: growable, concurrency-safe structures (striped bitsets /
 * ConcurrentHashMap) sized on demand.
 */
package org.hyrts.next.agent.rt;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class InMemoryCoverageCollector implements CoverageCollector {

    private final ConcurrentMap<String, Buckets> coverageByTest = new ConcurrentHashMap<>();
    private final Buckets unattributed = new Buckets();
    /** Where this thread's probes land right now - its active test class's buckets, or null (the gap). */
    private final ThreadLocal<Buckets> active = new ThreadLocal<>();

    @Override
    public void classCovered(String className) {
        target().classes.add(className);
    }

    @Override
    public void methodCovered(String methodKey) {
        target().methods.add(methodKey);
    }

    @Override
    public void blockCovered(String blockKey) {
        target().blocks.add(blockKey);
    }

    /** The bucket this thread's probes belong to right now - its active test's, or the unattributed set. */
    private Buckets target() {
        Buckets a = active.get();
        return a != null ? a : unattributed;
    }

    @Override
    public void testClassStarted(String testClassName) {
        Buckets covered = coverageByTest.computeIfAbsent(testClassName, t -> new Buckets());
        drainUnattributedInto(covered);
        active.set(covered);
    }

    @Override
    public CoverageSnapshot testClassFinished(String testClassName) {
        active.remove();
        return merge(coverageByTest.remove(testClassName));
    }

    /**
     * Drains every still-open test class by reading only the shared {@code coverageByTest} map, NOT
     * this thread's {@code active} ThreadLocal - a JVM shutdown hook runs on its own thread where that
     * is always null, so relying on it would flush nothing. After a normal run the listeners have already
     * finished every class, so this returns an empty map.
     */
    @Override
    public Map<String, CoverageSnapshot> sessionFinished() {
        active.remove();
        Map<String, CoverageSnapshot> dangling = new LinkedHashMap<>();
        for (Iterator<Map.Entry<String, Buckets>> it = coverageByTest.entrySet().iterator();
             it.hasNext(); ) {
            Map.Entry<String, Buckets> entry = it.next();
            it.remove();
            dangling.put(entry.getKey(), merge(entry.getValue()));
        }
        return dangling;
    }

    /**
     * Folds the unattributed set into {@code covered}, clearing it only while this is the sole live
     * test class - under parallel execution another thread's class may still be owed the same probes.
     */
    private void drainUnattributedInto(Buckets covered) {
        if (unattributed.isEmpty()) {
            return;
        }
        covered.addAll(unattributed);
        if (coverageByTest.size() == 1) {
            unattributed.clear();
        }
    }

    /** Snapshot of the class's own probes plus any still-pending unattributed probes. */
    private CoverageSnapshot merge(Buckets covered) {
        if (covered == null) {
            return CoverageSnapshot.of(unattributed.classes, unattributed.methods,
                    unattributed.blocks);
        }
        Buckets merged = new Buckets();
        merged.addAll(covered);
        merged.addAll(unattributed);
        return CoverageSnapshot.of(merged.classes, merged.methods, merged.blocks);
    }

    /** One test class's three coverage granularities, kept side by side. */
    private static final class Buckets {
        final Set<String> classes = ConcurrentHashMap.newKeySet();
        final Set<String> methods = ConcurrentHashMap.newKeySet();
        final Set<String> blocks = ConcurrentHashMap.newKeySet();

        boolean isEmpty() {
            return classes.isEmpty() && methods.isEmpty() && blocks.isEmpty();
        }

        void addAll(Buckets other) {
            classes.addAll(other.classes);
            methods.addAll(other.methods);
            blocks.addAll(other.blocks);
        }

        void clear() {
            classes.clear();
            methods.clear();
            blocks.clear();
        }
    }
}
