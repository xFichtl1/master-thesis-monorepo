package org.hyrts.next.core.diff;

import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.model.MethodKey;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HybridLevelTransformerTest {

    private final HybridLevelTransformer transformer = new HybridLevelTransformer();

    private static MethodKey method(String owner, String name) {
        return new MethodKey(owner, name, "()V");
    }

    @Test
    void emptyHybridLevelReturnsInputUnchanged() {
        MethodKey added = method("Foo", "bar");
        Map<MethodChangeType, Set<MethodKey>> raw = new EnumMap<>(MethodChangeType.class);
        raw.put(MethodChangeType.ADDED_INSTANCE_METHOD, Collections.singleton(added));

        Map<MethodChangeType, Set<MethodKey>> result =
                transformer.transform(raw, Collections.emptySet());

        assertSame(raw, result);
    }

    @Test
    void dropsOnlyMatchingTypeWhenClassHasNoOtherChanges() {
        MethodKey added = method("Foo", "bar");
        Map<MethodChangeType, Set<MethodKey>> raw = new EnumMap<>(MethodChangeType.class);
        raw.put(MethodChangeType.ADDED_INSTANCE_METHOD, Collections.singleton(added));

        Map<MethodChangeType, Set<MethodKey>> result = transformer.transform(raw,
                setOf(MethodChangeType.ADDED_INSTANCE_METHOD));

        assertTrue(result.getOrDefault(MethodChangeType.ADDED_INSTANCE_METHOD, Collections.emptySet())
                .isEmpty());
    }

    @Test
    void wholeClassSubsumptionDropsUntransformedCoLocatedChangeToo() {
        // Foo has both an AIM (transformed) and a DIM (NOT transformed) in the same build.
        MethodKey added = method("Foo", "added");
        MethodKey deleted = method("Foo", "deleted");
        Map<MethodChangeType, Set<MethodKey>> raw = new EnumMap<>(MethodChangeType.class);
        raw.put(MethodChangeType.ADDED_INSTANCE_METHOD, Collections.singleton(added));
        raw.put(MethodChangeType.DELETED_INSTANCE_METHOD, Collections.singleton(deleted));

        Map<MethodChangeType, Set<MethodKey>> result = transformer.transform(raw,
                setOf(MethodChangeType.ADDED_INSTANCE_METHOD));

        assertFalse(result.containsKey(MethodChangeType.ADDED_INSTANCE_METHOD));
        assertFalse(result.containsKey(MethodChangeType.DELETED_INSTANCE_METHOD));
    }

    @Test
    void unrelatedClassIsUnaffectedByAnotherClassBeingSubsumed() {
        MethodKey transformedAway = method("Foo", "added");
        MethodKey untouched = method("Bar", "deleted");
        Map<MethodChangeType, Set<MethodKey>> raw = new EnumMap<>(MethodChangeType.class);
        raw.put(MethodChangeType.ADDED_INSTANCE_METHOD, Collections.singleton(transformedAway));
        raw.put(MethodChangeType.DELETED_INSTANCE_METHOD, Collections.singleton(untouched));

        Map<MethodChangeType, Set<MethodKey>> result = transformer.transform(raw,
                setOf(MethodChangeType.ADDED_INSTANCE_METHOD));

        assertEquals(Collections.singleton(untouched),
                result.get(MethodChangeType.DELETED_INSTANCE_METHOD));
        assertFalse(result.containsKey(MethodChangeType.ADDED_INSTANCE_METHOD));
    }

    private static Set<MethodChangeType> setOf(MethodChangeType type) {
        Set<MethodChangeType> set = new LinkedHashSet<>();
        set.add(type);
        return set;
    }
}
