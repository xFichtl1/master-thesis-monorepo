/*
 * Instance-based inheritance/interface graph built from ClassSummary supertype info.
 * Answers subtype queries and 'which classes inherit method m from X without overriding it'
 * for lookup-change computation.
 */
package org.hyrts.next.core.diff;

import org.hyrts.next.core.checksum.ClassSummary;
import org.hyrts.next.core.model.MethodKey;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class ClassInheritanceGraph {

    /** superclass/interface name -> direct subtypes analyzed in this snapshot. */
    private final Map<String, Set<String>> directSubtypes = new HashMap<>();
    private final Map<String, ClassSummary> byName = new HashMap<>();

    public ClassInheritanceGraph(Collection<ClassSummary> classes) {
        for (ClassSummary summary : classes) {
            byName.put(summary.className(), summary);
        }
        for (ClassSummary summary : classes) {
            if (summary.superName() != null) {
                addEdge(summary.superName(), summary.className());
            }
            for (String iface : summary.interfaces()) {
                addEdge(iface, summary.className());
            }
        }
    }

    private void addEdge(String supertype, String subtype) {
        directSubtypes.computeIfAbsent(supertype, k -> new LinkedHashSet<>()).add(subtype);
    }

    /** Classes that directly extend/implement {@code typeName}. */
    public Set<String> directSubtypesOf(String typeName) {
        return Collections.unmodifiableSet(directSubtypes.getOrDefault(typeName, Collections.emptySet()));
    }

    /**
     * Every class transitively extending/implementing {@code typeName} within the analyzed
     * snapshot. Supertypes outside the scope (JDK, libraries) simply have no entry and
     * contribute no subtypes.
     */
    public Set<String> allSubtypesOf(String typeName) {
        Set<String> result = new LinkedHashSet<>();
        Deque<String> pending = new ArrayDeque<>(directSubtypesOf(typeName));
        Set<String> visited = new HashSet<>();
        while (!pending.isEmpty()) {
            String next = pending.poll();
            if (!visited.add(next)) {
                continue;
            }
            result.add(next);
            pending.addAll(directSubtypesOf(next));
        }
        return result;
    }

    /** The parsed summary for a class in this snapshot, or {@code null} if out of scope. */
    public ClassSummary summaryOf(String typeName) {
        return byName.get(typeName);
    }

    /**
     * Simulates JVM virtual dispatch: starting at {@code startClass}, walks up the superclass
     * chain and returns the dotted name of the first class that declares an overridable instance
     * method matching {@code name}/{@code descriptor}. Returns {@code null} if resolution
     * leaves the analyzed scope (the declaring class is a JDK/library type) without a match.
     */
    public String resolveInstanceMethod(String startClass, String name, String descriptor) {
        MethodKey target = new MethodKey("", name, descriptor);
        String current = startClass;
        while (current != null) {
            ClassSummary summary = byName.get(current);
            if (summary == null) {
                return null;
            }
            for (MethodKey declared : summary.overridableInstanceMethods()) {
                if (declared.sameSignature(target)) {
                    return current;
                }
            }
            current = summary.superName();
        }
        return null;
    }

    /**
     * True if {@code subtype} inherits {@code method} from {@code declaringClass} rather than
     * overriding it itself.
     */
    public boolean inheritsWithoutOverride(String subtype, MethodKey method) {
        String resolved = resolveInstanceMethod(subtype, method.name(), method.descriptor());
        return resolved != null && resolved.equals(method.ownerClassName())
                && !subtype.equals(method.ownerClassName());
    }
}
