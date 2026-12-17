/* What one test class covered, handed back at the test-class boundary. */
package org.hyrts.next.agent.rt;

import org.hyrts.next.core.model.BlockKey;
import org.hyrts.next.core.model.MethodKey;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

public final class CoverageSnapshot {

    private static final CoverageSnapshot EMPTY =
            new CoverageSnapshot(Collections.<String>emptySet(), Collections.<MethodKey>emptySet(),
                    Collections.<BlockKey>emptySet());

    private final Set<String> classes;
    private final Set<MethodKey> methods;
    private final Set<BlockKey> blocks;

    private CoverageSnapshot(Set<String> classes, Set<MethodKey> methods, Set<BlockKey> blocks) {
        this.classes = classes;
        this.methods = methods;
        this.blocks = blocks;
    }

    public static CoverageSnapshot empty() {
        return EMPTY;
    }

    /**
     * Builds a snapshot from raw probe payloads: dotted class names and canonical MethodKey
     * strings. Method owners are folded into the class set.
     */
    public static CoverageSnapshot of(Set<String> probedClasses, Set<String> probedMethods) {
        return of(probedClasses, probedMethods, Collections.<String>emptySet());
    }

    /** As {@link #of(Set, Set)}, plus canonical BlockKey strings. */
    public static CoverageSnapshot of(Set<String> probedClasses, Set<String> probedMethods,
                                       Set<String> probedBlocks) {
        if (probedClasses.isEmpty() && probedMethods.isEmpty() && probedBlocks.isEmpty()) {
            return EMPTY;
        }
        Set<String> allClasses = new LinkedHashSet<>(probedClasses);
        Set<MethodKey> allMethods = new HashSet<>();
        for (String probed : probedMethods) {
            MethodKey key = MethodKey.parse(probed);
            allMethods.add(key);
            allClasses.add(key.ownerClassName());
        }
        Set<BlockKey> allBlocks = new HashSet<>();
        for (String probed : probedBlocks) {
            BlockKey key = BlockKey.parse(probed);
            allBlocks.add(key);
            allMethods.add(key.method());
            allClasses.add(key.method().ownerClassName());
        }
        return new CoverageSnapshot(Collections.unmodifiableSet(allClasses),
                Collections.unmodifiableSet(allMethods), Collections.unmodifiableSet(allBlocks));
    }

    /** Dotted names of every class this test depends on, including the owners of {@link #methods()}. */
    public Set<String> classes() {
        return classes;
    }

    /** Methods this test entered. Empty when coverage was collected at CLASS level. */
    public Set<MethodKey> methods() {
        return methods;
    }

    /** Blocks this test executed. Empty unless coverage was collected at BLOCK level. */
    public Set<BlockKey> blocks() {
        return blocks;
    }

    public boolean isEmpty() {
        return classes.isEmpty() && methods.isEmpty() && blocks.isEmpty();
    }

    @Override
    public String toString() {
        return "CoverageSnapshot[classes=" + classes.size() + ", methods=" + methods.size()
                + ", blocks=" + blocks.size() + "]";
    }
}
