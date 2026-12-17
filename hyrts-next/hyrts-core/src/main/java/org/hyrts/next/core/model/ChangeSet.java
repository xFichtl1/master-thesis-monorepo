/*
 * Immutable result of a version diff: file-level changes grouped by FileChangeType,
 * method-level changes grouped by MethodChangeType (values are MethodKeys), LC entries, and
 * (for HyRTSb) the set of methods whose basic-block diff found real semantic change. Also
 * exposes the per-type counts.
 */
package org.hyrts.next.core.model;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public final class ChangeSet {

    /** Pairs a subtype with a method it inherits without overriding. */
    public static final class LcEntry {
        private final String subtype;
        private final MethodKey inheritedMethod;

        public LcEntry(String subtype, MethodKey inheritedMethod) {
            this.subtype = subtype;
            this.inheritedMethod = inheritedMethod;
        }

        public String subtype() {
            return subtype;
        }

        public MethodKey inheritedMethod() {
            return inheritedMethod;
        }

        @Override
        public String toString() {
            return "<" + subtype + ", " + inheritedMethod + ">";
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof LcEntry)) return false;
            LcEntry that = (LcEntry) o;
            return subtype.equals(that.subtype) && inheritedMethod.equals(that.inheritedMethod);
        }

        @Override
        public int hashCode() {
            return subtype.hashCode() * 31 + inheritedMethod.hashCode();
        }
    }

    private final Map<FileChangeType, Set<String>> fileChanges;
    private final Map<MethodChangeType, Set<MethodKey>> methodChanges;
    private final Set<LcEntry> lookupChanges;
    private final Set<BlockKey> blockChanges;
    private final Set<MethodKey> refinedMethods;

    private ChangeSet(Map<FileChangeType, Set<String>> fileChanges,
                       Map<MethodChangeType, Set<MethodKey>> methodChanges,
                       Set<LcEntry> lookupChanges, Set<BlockKey> blockChanges,
                       Set<MethodKey> refinedMethods) {
        this.fileChanges = fileChanges;
        this.methodChanges = methodChanges;
        this.lookupChanges = lookupChanges;
        this.blockChanges = blockChanges;
        this.refinedMethods = refinedMethods;
    }

    public Set<String> fileChanges(FileChangeType type) {
        return fileChanges.getOrDefault(type, Collections.emptySet());
    }

    public Set<MethodKey> methodChanges(MethodChangeType type) {
        return methodChanges.getOrDefault(type, Collections.emptySet());
    }

    public Set<LcEntry> lookupChanges() {
        return lookupChanges;
    }

    /**
     * Changed basic blocks of CHANGED methods, populated only at CoverageLevel.BLOCK (HyRTSb).
     */
    public Set<BlockKey> blockChanges() {
        return blockChanges;
    }

    /**
     * The methods {@link #blockChanges()} localized a change inside, computed once at build time so
     * selection can ask "do blocks decide this method?" without scanning.
     */
    public Set<MethodKey> refinedMethods() {
        return refinedMethods;
    }

    public boolean isEmpty() {
        return fileChanges.values().stream().allMatch(Set::isEmpty)
                && methodChanges.values().stream().allMatch(Set::isEmpty)
                && lookupChanges.isEmpty()
                && blockChanges.isEmpty();
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        for (FileChangeType type : FileChangeType.values()) {
            sb.append(type.mnemonic()).append('=').append(fileChanges(type).size()).append(' ');
        }
        for (MethodChangeType type : MethodChangeType.values()) {
            if (!methodChanges(type).isEmpty()) {
                sb.append(type.letter()).append('=').append(methodChanges(type).size()).append(' ');
            }
        }
        sb.append("LC=").append(lookupChanges.size());
        if (!blockChanges.isEmpty()) {
            sb.append(" BLK=").append(blockChanges.size())
                    .append('/').append(refinedMethods.size()).append("m");
        }
        return sb.toString();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final Map<FileChangeType, Set<String>> fileChanges = new EnumMap<>(FileChangeType.class);
        private final Map<MethodChangeType, Set<MethodKey>> methodChanges = new EnumMap<>(MethodChangeType.class);
        private final Set<LcEntry> lookupChanges = new LinkedHashSet<>();
        private final Set<BlockKey> blockChanges = new LinkedHashSet<>();

        /** Records a CHANGED method's change as localized to one block; see BlockLevelDiff. */
        public Builder addBlockChange(MethodKey method, int blockId) {
            blockChanges.add(new BlockKey(method, blockId));
            return this;
        }

        public Builder addFileChange(FileChangeType type, String className) {
            fileChanges.computeIfAbsent(type, t -> new LinkedHashSet<>()).add(className);
            return this;
        }

        public Builder addMethodChange(MethodChangeType type, MethodKey method) {
            methodChanges.computeIfAbsent(type, t -> new LinkedHashSet<>()).add(method);
            return this;
        }

        public Builder addLookupChange(String subtype, MethodKey inheritedMethod) {
            lookupChanges.add(new LcEntry(subtype, inheritedMethod));
            return this;
        }

        public ChangeSet build() {
            Map<FileChangeType, Set<String>> f = new EnumMap<>(FileChangeType.class);
            fileChanges.forEach((k, v) -> f.put(k, Collections.unmodifiableSet(new LinkedHashSet<>(v))));
            Map<MethodChangeType, Set<MethodKey>> m = new EnumMap<>(MethodChangeType.class);
            methodChanges.forEach((k, v) -> m.put(k, Collections.unmodifiableSet(new LinkedHashSet<>(v))));
            Set<MethodKey> refined = new LinkedHashSet<>();
            for (BlockKey block : blockChanges) {
                refined.add(block.method());
            }
            return new ChangeSet(Collections.unmodifiableMap(f), Collections.unmodifiableMap(m),
                    Collections.unmodifiableSet(new LinkedHashSet<>(lookupChanges)),
                    Collections.unmodifiableSet(new LinkedHashSet<>(blockChanges)),
                    Collections.unmodifiableSet(refined));
        }
    }
}
