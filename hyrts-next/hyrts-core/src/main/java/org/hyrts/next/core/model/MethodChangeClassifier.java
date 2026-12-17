/*
 * Classifies the differences between the old and new per-method checksum maps of ONE class into
 * MethodChangeType buckets: added/deleted/changed x initializer/static/instance.
 */
package org.hyrts.next.core.model;

import org.hyrts.next.core.checksum.ClassSummary;
import org.hyrts.next.core.checksum.MethodChecksum;

import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class MethodChangeClassifier {

    private static final Map<MethodChangeType.Scope, Map<MethodChangeType.Operation, MethodChangeType>>
            BY_SCOPE_AND_OPERATION = buildLookup();

    public Map<MethodChangeType, Set<MethodKey>> classify(ClassSummary oldSummary, ClassSummary newSummary) {
        Map<MethodChangeType, Set<MethodKey>> result = new EnumMap<>(MethodChangeType.class);

        Set<MethodKey> oldInstance = new LinkedHashSet<>(oldSummary.overridableInstanceMethods());
        Set<MethodKey> newInstance = new LinkedHashSet<>(newSummary.overridableInstanceMethods());
        Set<MethodKey> addedInstance = new LinkedHashSet<>(newInstance);
        addedInstance.removeAll(oldInstance);
        Set<MethodKey> deletedInstance = new LinkedHashSet<>(oldInstance);
        deletedInstance.removeAll(newInstance);
        putIfNotEmpty(result, MethodChangeType.ADDED_INSTANCE_METHOD, addedInstance);
        putIfNotEmpty(result, MethodChangeType.DELETED_INSTANCE_METHOD, deletedInstance);

        Map<MethodKey, MethodChecksum> oldChecksums = oldSummary.methodChecksums();
        Map<MethodKey, MethodChecksum> newChecksums = newSummary.methodChecksums();

        for (Map.Entry<MethodKey, MethodChecksum> entry : oldChecksums.entrySet()) {
            MethodKey method = entry.getKey();
            MethodChecksum oldChecksum = entry.getValue();
            MethodChecksum newChecksum = newChecksums.get(method);
            MethodChangeType.Scope scope = scopeOf(method, oldChecksum);
            if (newChecksum == null) {
                if (scope != MethodChangeType.Scope.INSTANCE_METHOD) {
                    add(result, typeFor(scope, MethodChangeType.Operation.DELETE), method);
                }
            } else if (!oldChecksum.checksumHex().equals(newChecksum.checksumHex())) {
                add(result, typeFor(scope, MethodChangeType.Operation.CHANGE), method);
            }
        }
        for (Map.Entry<MethodKey, MethodChecksum> entry : newChecksums.entrySet()) {
            MethodKey method = entry.getKey();
            if (oldChecksums.containsKey(method)) {
                continue;
            }
            MethodChangeType.Scope scope = scopeOf(method, entry.getValue());
            if (scope != MethodChangeType.Scope.INSTANCE_METHOD) {
                add(result, typeFor(scope, MethodChangeType.Operation.ADD), method);
            }
        }
        return result;
    }

    private static MethodChangeType.Scope scopeOf(MethodKey method, MethodChecksum checksum) {
        if (method.name().equals("<clinit>")) {
            return MethodChangeType.Scope.STATIC_INITIALIZER;
        }
        if (method.name().equals("<init>")) {
            return MethodChangeType.Scope.INSTANCE_INITIALIZER;
        }
        return checksum.isStatic() ? MethodChangeType.Scope.STATIC_METHOD : MethodChangeType.Scope.INSTANCE_METHOD;
    }

    private static MethodChangeType typeFor(MethodChangeType.Scope scope, MethodChangeType.Operation operation) {
        return BY_SCOPE_AND_OPERATION.get(scope).get(operation);
    }

    private static void add(Map<MethodChangeType, Set<MethodKey>> result, MethodChangeType type, MethodKey method) {
        result.computeIfAbsent(type, t -> new LinkedHashSet<>()).add(method);
    }

    private static void putIfNotEmpty(Map<MethodChangeType, Set<MethodKey>> result, MethodChangeType type,
                                       Set<MethodKey> methods) {
        if (!methods.isEmpty()) {
            result.put(type, methods);
        }
    }

    private static Map<MethodChangeType.Scope, Map<MethodChangeType.Operation, MethodChangeType>> buildLookup() {
        Map<MethodChangeType.Scope, Map<MethodChangeType.Operation, MethodChangeType>> table =
                new EnumMap<>(MethodChangeType.Scope.class);
        for (MethodChangeType type : MethodChangeType.values()) {
            if (type == MethodChangeType.LOOKUP_CHANGE) {
                continue;
            }
            table.computeIfAbsent(type.scope(), s -> new EnumMap<>(MethodChangeType.Operation.class))
                    .put(type.operation(), type);
        }
        return table;
    }
}
