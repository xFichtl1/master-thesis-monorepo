/*
 * Orchestrates change computation between the committed old-version snapshot (from
 * ChecksumStore) and the new build output: computes new
 * ClassSummaries, classifies changes, derives LCs, optionally block-diffs,
 * applies the HybridLevel transformation, and returns a ChangeSet.
 */
package org.hyrts.next.core.diff;

import org.hyrts.next.core.checksum.ClassFileParser;
import org.hyrts.next.core.checksum.ClassSummary;
import org.hyrts.next.core.checksum.MethodChecksum;
import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.model.ChangeSet;
import org.hyrts.next.core.model.FileChangeType;
import org.hyrts.next.core.model.MethodChangeClassifier;
import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.store.AuxiliaryGraphCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class VersionDiffEngine {

    private static final Logger log = LoggerFactory.getLogger(VersionDiffEngine.class);

    /** The ChangeSet plus the freshly-parsed new snapshot. */
    public static final class Result {
        private final ChangeSet changeSet;
        private final Map<String, ClassSummary> newSnapshot;

        public Result(ChangeSet changeSet, Map<String, ClassSummary> newSnapshot) {
            this.changeSet = changeSet;
            this.newSnapshot = newSnapshot;
        }

        public ChangeSet changeSet() {
            return changeSet;
        }

        public Map<String, ClassSummary> newSnapshot() {
            return newSnapshot;
        }
    }

    private final ClasspathScanner scanner;
    private final ClassFileParser parser;
    private final MethodChangeClassifier methodChangeClassifier;
    private final LookupChangeComputer lookupChangeComputer;
    private final HybridLevelTransformer hybridLevelTransformer;
    private final HyRtsConfig config;
    /** When null, auxiliary jars are scanned fresh every diff. */
    private final AuxiliaryGraphCache auxCache;

    public VersionDiffEngine(ClasspathScanner scanner, ClassFileParser parser,
                              MethodChangeClassifier methodChangeClassifier,
                              LookupChangeComputer lookupChangeComputer,
                              HybridLevelTransformer hybridLevelTransformer,
                              HyRtsConfig config) {
        this(scanner, parser, methodChangeClassifier, lookupChangeComputer, hybridLevelTransformer,
                config, null);
    }

    public VersionDiffEngine(ClasspathScanner scanner, ClassFileParser parser,
                              MethodChangeClassifier methodChangeClassifier,
                              LookupChangeComputer lookupChangeComputer,
                              HybridLevelTransformer hybridLevelTransformer,
                              HyRtsConfig config, AuxiliaryGraphCache auxCache) {
        this.scanner = scanner;
        this.parser = parser;
        this.methodChangeClassifier = methodChangeClassifier;
        this.lookupChangeComputer = lookupChangeComputer;
        this.hybridLevelTransformer = hybridLevelTransformer;
        this.config = config;
        this.auxCache = auxCache;
    }

    public Result diff(Map<String, ClassSummary> oldSnapshot, Path newRoot) throws IOException {
        return diff(oldSnapshot, newRoot, Collections.emptyList());
    }

    /**
     * Like {@link #diff(Map, Path)}, but {@code extraClasspathRoots} (dependency jars, sibling
     * reactor module output directories) are scanned to widen the inheritance graphs used for
     * lookup-change resolution ONLY.
     */
    public Result diff(Map<String, ClassSummary> oldSnapshot, Path newRoot, List<Path> extraClasspathRoots)
            throws IOException {
        return diff(oldSnapshot, Collections.singletonList(newRoot), extraClasspathRoots);
    }

    /**
     * Like {@link #diff(Map, Path, List)}, but every root in {@code newRoots} is diffed: all of
     * them are scanned into one new snapshot, so a change to a class under any of them is an
     * ordinary file/method change.
     */
    public Result diff(Map<String, ClassSummary> oldSnapshot, List<Path> newRoots,
                        List<Path> extraClasspathRoots) throws IOException {
        Map<String, ClassSummary> newSnapshot = new LinkedHashMap<>();
        for (Path newRoot : newRoots) {
            if (newRoot == null || !Files.exists(newRoot)) {
                continue;
            }
            for (ClassFileSource source : scanner.scan(newRoot, config)) {
                ClassSummary summary = parser.parse(source.bytes());
                newSnapshot.putIfAbsent(summary.className(), summary);
            }
        }

        ChangeSet.Builder builder = ChangeSet.builder();

        if (oldSnapshot == null || oldSnapshot.isEmpty()) {
            for (String name : newSnapshot.keySet()) {
                builder.addFileChange(FileChangeType.ADDED_FILE, name);
            }
            return new Result(builder.build(), newSnapshot);
        }

        Set<String> allNames = new LinkedHashSet<>(newSnapshot.keySet());
        allNames.addAll(oldSnapshot.keySet());

        Map<MethodChangeType, Set<MethodKey>> rawMethodChanges = new EnumMap<>(MethodChangeType.class);

        for (String name : allNames) {
            ClassSummary oldSummary = oldSnapshot.get(name);
            ClassSummary newSummary = newSnapshot.get(name);

            if (newSummary == null) {
                builder.addFileChange(FileChangeType.DELETED_FILE, name);
            } else if (oldSummary == null) {
                builder.addFileChange(FileChangeType.ADDED_FILE, name);
            } else if (!Objects.equals(oldSummary.headerChecksum(), newSummary.headerChecksum())) {
                builder.addFileChange(FileChangeType.CLASS_HEADER_CHANGE, name);
            } else if (!oldSummary.contentHash().equals(newSummary.contentHash())) {
                builder.addFileChange(FileChangeType.CHANGED_FILE, name);
                Map<MethodChangeType, Set<MethodKey>> methodChanges =
                        methodChangeClassifier.classify(oldSummary, newSummary);
                for (Map.Entry<MethodChangeType, Set<MethodKey>> entry : methodChanges.entrySet()) {
                    rawMethodChanges.computeIfAbsent(entry.getKey(), t -> new LinkedHashSet<>())
                            .addAll(entry.getValue());
                }
            }
            // else: content hash unchanged -> no change recorded for this class.
        }

        Map<MethodChangeType, Set<MethodKey>> retainedMethodChanges =
                hybridLevelTransformer.transform(rawMethodChanges, config.hybridLevel());
        for (Map.Entry<MethodChangeType, Set<MethodKey>> entry : retainedMethodChanges.entrySet()) {
            for (MethodKey method : entry.getValue()) {
                builder.addMethodChange(entry.getKey(), method);
            }
        }

        // Block refinement runs over the RETAINED changes
        if (config.coverageLevel() != null && config.coverageLevel().satisfies(CoverageLevel.BLOCK)) {
            addBlockChanges(builder, retainedMethodChanges, oldSnapshot, newSnapshot);
        }

        Set<MethodKey> addedInstanceMethods = retainedMethodChanges.getOrDefault(
                MethodChangeType.ADDED_INSTANCE_METHOD, Collections.emptySet());
        Set<MethodKey> deletedInstanceMethods = retainedMethodChanges.getOrDefault(
                MethodChangeType.DELETED_INSTANCE_METHOD, Collections.emptySet());

        Map<String, ClassSummary> auxiliary = scanAuxiliary(extraClasspathRoots);
        ClassInheritanceGraph newGraph = new ClassInheritanceGraph(mergeForGraph(auxiliary, newSnapshot));
        ClassInheritanceGraph oldGraph = new ClassInheritanceGraph(mergeForGraph(auxiliary, oldSnapshot));
        addLcEntries(builder, lookupChangeComputer.compute(newGraph, oldGraph, addedInstanceMethods));
        addLcEntries(builder, lookupChangeComputer.compute(oldGraph, oldGraph, deletedInstanceMethods));

        return new Result(builder.build(), newSnapshot);
    }

    /** Localizes every CHANGED method to the blocks that actually differ (HyRTSb). */
    private void addBlockChanges(ChangeSet.Builder builder,
                                  Map<MethodChangeType, Set<MethodKey>> retainedMethodChanges,
                                  Map<String, ClassSummary> oldSnapshot,
                                  Map<String, ClassSummary> newSnapshot) {
        for (Map.Entry<MethodChangeType, Set<MethodKey>> entry : retainedMethodChanges.entrySet()) {
            MethodChangeType type = entry.getKey();
            if (type.operation() != MethodChangeType.Operation.CHANGE
                    || type == MethodChangeType.LOOKUP_CHANGE) {
                continue;
            }
            for (MethodKey method : entry.getValue()) {
                MethodChecksum oldChecksum = methodChecksum(oldSnapshot, method);
                MethodChecksum newChecksum = methodChecksum(newSnapshot, method);
                if (oldChecksum == null || newChecksum == null) {
                    continue; // no baseline to compare against, stays a method-level change
                }
                BlockLevelDiff.Result result = BlockLevelDiff.diff(oldChecksum, newChecksum);
                for (Integer blockId : result.changedBlockIds()) {
                    builder.addBlockChange(method, blockId);
                }
            }
        }
    }

    private static MethodChecksum methodChecksum(Map<String, ClassSummary> snapshot, MethodKey method) {
        ClassSummary summary = snapshot.get(method.ownerClassName());
        return summary == null ? null : summary.methodChecksums().get(method);
    }

    /**
     * Scans every extra classpath root into a name -> ClassSummary map, for widening inheritance
     * resolution only.
     */
    private Map<String, ClassSummary> scanAuxiliary(List<Path> extraClasspathRoots) {
        Map<String, ClassSummary> result = new LinkedHashMap<>();
        for (Path root : extraClasspathRoots) {
            if (root == null || !Files.exists(root)) {
                continue;
            }
            boolean cacheable = auxCache != null && isJar(root);
            if (cacheable) {
                Optional<Map<String, ClassSummary>> cached = auxCache.get(root);
                if (cached.isPresent()) {
                    mergeInto(result, cached.get().values());
                    continue;
                }
            }
            try {
                Map<String, ClassSummary> scanned = new LinkedHashMap<>();
                for (ClassFileSource source : scanner.scan(root)) {
                    ClassSummary summary;
                    try {
                        summary = parser.parse(source.bytes());
                    } catch (RuntimeException e) {
                        log.warn("skipping unreadable class {} in extra classpath root {}: {}",
                                source.className(), root, e.toString());
                        continue;
                    }
                    scanned.putIfAbsent(summary.className(), summary);
                }
                if (cacheable) {
                    auxCache.put(root, scanned);
                }
                mergeInto(result, scanned.values());
            } catch (IOException e) {
                log.warn("failed to scan extra classpath root {} for inheritance resolution - "
                        + "AIM/DIM/lookup-change involving supertypes/subtypes from this root may "
                        + "be mis-classified", root, e);
            }
        }
        return result;
    }

    private static void mergeInto(Map<String, ClassSummary> result, Collection<ClassSummary> summaries) {
        for (ClassSummary summary : summaries) {
            result.putIfAbsent(summary.className(), summary);
        }
    }

    private static boolean isJar(Path root) {
        return Files.isRegularFile(root)
                && root.getFileName().toString().toLowerCase().endsWith(".jar");
    }

    /**
     * {@code primary} (the actually-diffed old/new snapshot) always wins over {@code auxiliary}
     * on a name collision.
     */
    private static Collection<ClassSummary> mergeForGraph(Map<String, ClassSummary> auxiliary,
                                                           Map<String, ClassSummary> primary) {
        if (auxiliary.isEmpty()) {
            return primary.values();
        }
        Map<String, ClassSummary> merged = new LinkedHashMap<>(auxiliary);
        merged.putAll(primary);
        return merged.values();
    }

    private static void addLcEntries(ChangeSet.Builder builder, Map<MethodKey, Set<String>> lcEntries) {
        for (Map.Entry<MethodKey, Set<String>> entry : lcEntries.entrySet()) {
            for (String subtype : entry.getValue()) {
                builder.addLookupChange(subtype, entry.getKey());
            }
        }
    }
}
