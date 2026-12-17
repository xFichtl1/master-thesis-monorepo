/*
 * Derives LC (lookup/dynamic-dispatch) changes when instance methods are added or deleted:
 * for an added/deleted X.m(), every subtype Y of X that does not itself define m()
 * gets an LC entry <Y, X.m()>
 */
package org.hyrts.next.core.diff;

import org.hyrts.next.core.model.MethodKey;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class LookupChangeComputer {

    /**
     * For each method in {@code addedOrDeletedInstanceMethods}, finds every type whose dynamic
     * dispatch of that signature changed, and pairs them with the method those types resolved to
     * BEFORE the change.
     *
     * @param graph    the snapshot to enumerate impacted subtypes in: the NEW graph for added
     *                 methods (subtypes may have been added with them), the OLD one for deleted
     *                 methods (the method only exists there).
     * @param oldGraph always the OLD graph, used to resolve what an impacted receiver used to
     *                 dispatch to - that, not the added/deleted method itself, is what the previous
     *                 run's coverage can contain.
     * @return insertion-ordered map from the PREVIOUSLY RESOLVED method to the types whose dispatch
     * of it changed; two changed methods that resolved to the same one merge.
     */
    public Map<MethodKey, Set<String>> compute(ClassInheritanceGraph graph,
                                                ClassInheritanceGraph oldGraph,
                                                Iterable<MethodKey> addedOrDeletedInstanceMethods) {
        Map<MethodKey, Set<String>> lcEntries = new LinkedHashMap<>();
        for (MethodKey method : addedOrDeletedInstanceMethods) {
            String owner = method.ownerClassName();

            String previousOwner = oldGraph.resolveInstanceMethod(owner, method.name(), method.descriptor());
            if (previousOwner == null) {
                continue;
            }
            MethodKey previouslyResolved = new MethodKey(previousOwner, method.name(), method.descriptor());

            // The changed class itself is always impacted
            Set<String> affected = new LinkedHashSet<>();
            affected.add(owner);
            for (String subtype : graph.allSubtypesOf(owner)) {
                if (graph.inheritsWithoutOverride(subtype, method)) {
                    affected.add(subtype);
                }
            }
            lcEntries.computeIfAbsent(previouslyResolved, k -> new LinkedHashSet<>()).addAll(affected);
        }
        return lcEntries;
    }
}
