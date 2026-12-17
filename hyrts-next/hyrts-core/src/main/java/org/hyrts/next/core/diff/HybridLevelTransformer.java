/*
 * Applies the HybridLevel flags to a raw classified change set: every method-level change of a
 * transformed type is promoted to a CHANGED_FILE entry for its owner class and subsumed method
 * entries are dropped.
 */
package org.hyrts.next.core.diff;

import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.model.MethodKey;

import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class HybridLevelTransformer {

    /**
     * @param rawMethodChanges method-level changes classified per-class, before LC computation
     * @param hybridLevel      the MethodChangeTypes configured to be transformed to file level
     * @return {@code rawMethodChanges} with every entry belonging to a class that has at least
     * one transformed-type change removed entirely (any type, not just the matching one)
     */
    public Map<MethodChangeType, Set<MethodKey>> transform(
            Map<MethodChangeType, Set<MethodKey>> rawMethodChanges, Set<MethodChangeType> hybridLevel) {

        Set<String> transformedClasses = new LinkedHashSet<>();
        for (Map.Entry<MethodChangeType, Set<MethodKey>> entry : rawMethodChanges.entrySet()) {
            if (hybridLevel.contains(entry.getKey())) {
                for (MethodKey method : entry.getValue()) {
                    transformedClasses.add(method.ownerClassName());
                }
            }
        }

        if (transformedClasses.isEmpty()) {
            return rawMethodChanges;
        }

        Map<MethodChangeType, Set<MethodKey>> retained = new EnumMap<>(MethodChangeType.class);
        for (Map.Entry<MethodChangeType, Set<MethodKey>> entry : rawMethodChanges.entrySet()) {
            Set<MethodKey> kept = new LinkedHashSet<>();
            for (MethodKey method : entry.getValue()) {
                if (!transformedClasses.contains(method.ownerClassName())) {
                    kept.add(method);
                }
            }
            if (!kept.isEmpty()) {
                retained.put(entry.getKey(), kept);
            }
        }
        return retained;
    }
}
