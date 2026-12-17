/* The one selection engine shared by every hybrid RTS variant. */
package org.hyrts.next.core.select;

import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.model.BlockKey;
import org.hyrts.next.core.model.ChangeSet;
import org.hyrts.next.core.model.ChangeSet.LcEntry;
import org.hyrts.next.core.model.FileChangeType;
import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.model.TestCoverage;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

final class ChangeMatcher implements RtsStrategy {

    /**
     * FRTS's setting: force every CHANGED_FILE to be matched against class coverage, whatever
     * granularity the record and the config carry.
     */
    final boolean fileLevelMatching;

    /**
     * HyRTSb's setting: let BLOCK coverage decide the methods the diff could refine, instead
     * of matching them at method level.
     */
    final boolean blockMatching;

    ChangeMatcher(boolean fileLevelMatching, boolean blockMatching) {
        this.fileLevelMatching = fileLevelMatching;
        this.blockMatching = blockMatching;
    }

    @Override
    public SelectionResult select(ChangeSet changeSet, Map<String, TestCoverage> testCoverage,
                           Set<String> currentTestClasses, Set<String> failedTests, HyRtsConfig config) {
        Set<String> selected = new LinkedHashSet<>();
        Set<String> excluded = new LinkedHashSet<>();
        Set<String> newTests = new LinkedHashSet<>();

        Set<String> classesWithMethodChanges = classesWithMethodChanges(changeSet);
        boolean classLevelCoverage = !config.coverageLevel().satisfies(CoverageLevel.METH);

        for (TestCoverage coverage : testCoverage.values()) {
            if (!currentTestClasses.contains(coverage.testClassName())) {
                continue;
            }
            if (isAffected(changeSet, coverage, classesWithMethodChanges, classLevelCoverage)) {
                selected.add(coverage.testClassName());
            } else {
                excluded.add(coverage.testClassName());
            }
        }

        for (String testClass : currentTestClasses) {
            if (!testCoverage.containsKey(testClass)) {
                newTests.add(testClass);
                selected.add(testClass);
            }
        }

        // Always-select rule (alongside new tests): a still-red test from the last run stays
        // selected until it goes green. A deleted red test (not in currentTestClasses) is dropped;
        // an affected/new red test is already selected, so this only rescues unaffected ones.
        for (String failed : failedTests) {
            if (currentTestClasses.contains(failed)) {
                selected.add(failed);
                excluded.remove(failed);
            }
        }

        return SelectionResult.of(selected, excluded, newTests);
    }

    /**
     * The classes whose change this ChangeSet expresses at method granularity.
     */
    private static Set<String> classesWithMethodChanges(ChangeSet changeSet) {
        Set<String> owners = new HashSet<>();
        for (MethodChangeType type : MethodChangeType.values()) {
            if (type == MethodChangeType.LOOKUP_CHANGE) {
                continue;
            }
            for (MethodKey changed : changeSet.methodChanges(type)) {
                owners.add(changed.ownerClassName());
            }
        }
        return owners;
    }

    private boolean isAffected(ChangeSet changeSet, TestCoverage coverage,
                               Set<String> classesWithMethodChanges, boolean classLevelCoverage) {
        // The test's OWN class file changed.
        String testClassName = coverage.testClassName();
        if (changeSet.fileChanges(FileChangeType.CHANGED_FILE).contains(testClassName)
                || changeSet.fileChanges(FileChangeType.CLASS_HEADER_CHANGE).contains(testClassName)) {
            return true;
        }

        Set<String> classCov = coverage.coveredClasses();
        for (String deletedClass : changeSet.fileChanges(FileChangeType.DELETED_FILE)) {
            if (classCov.contains(deletedClass)) {
                return true;
            }
        }
        for (String changedClassHeader : changeSet.fileChanges(FileChangeType.CLASS_HEADER_CHANGE)) {
            if (classCov.contains(changedClassHeader)) {
                return true;
            }
        }
        Set<MethodKey> methodCov = coverage.coveredMethods();
        // Without method coverage to match against, every CHANGED_FILE has to be taken
        // at file level or the test would be excluded on no evidence at all.
        boolean fileLevelForEveryChangedFile = fileLevelMatching || classLevelCoverage || methodCov.isEmpty();
        for (String changedClass : changeSet.fileChanges(FileChangeType.CHANGED_FILE)) {
            if (!fileLevelForEveryChangedFile && classesWithMethodChanges.contains(changedClass)) {
                // The change is expressed at method level for this class - the loops below decide,
                // so merely depending on the class is not enough to be affected by it.
                continue;
            }
            if (classCov.contains(changedClass)) {
                return true;
            }
        }

        // HyRTSb. Blocks may only decide for a method the diff actually refined AND a record that
        // actually carries block data.
        boolean blocksDecide = blockMatching && !coverage.coveredBlocks().isEmpty();
        for (MethodChangeType type : MethodChangeType.values()) {
            if (type == MethodChangeType.LOOKUP_CHANGE) {
                continue;
            }
            boolean staticInitializer = type.scope() == MethodChangeType.Scope.STATIC_INITIALIZER;
            for (MethodKey changed : changeSet.methodChanges(type)) {
                if (staticInitializer) {
                    // <clinit> runs once per JVM, inside whichever test touched the class first, so
                    // only that test recorded it. Every test that used the class depends on it.
                    if (classCov.contains(changed.ownerClassName())) {
                        return true;
                    }
                    continue;
                }
                if (blocksDecide && changeSet.refinedMethods().contains(changed)) {
                    // The block loop below is this method's match.
                    continue;
                }
                if (methodCov.contains(changed)) {
                    return true;
                }
            }
        }
        if (blocksDecide) {
            for (BlockKey changedBlock : changeSet.blockChanges()) {
                if (coverage.coveredBlocks().contains(changedBlock)) {
                    return true;
                }
            }
        }
        // LC matching. With receiver types recorded (traceRTInfo), an <X, Y.m()> entry is matched
        // against the RECEIVER-keyed record X#m
        boolean receiverTypesRecorded = coverage.traceRTInfo();
        for (LcEntry lc : changeSet.lookupChanges()) {
            MethodKey inherited = lc.inheritedMethod();
            MethodKey probe = receiverTypesRecorded
                    ? new MethodKey(lc.subtype(), inherited.name(), inherited.descriptor())
                    : inherited;
            if (methodCov.contains(probe)) {
                return true;
            }
        }

        return false;
    }
}
