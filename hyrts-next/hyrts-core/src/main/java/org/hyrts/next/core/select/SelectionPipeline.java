/*
 * `select` pipeline every front end runs: load the committed baseline, diff the new class
 * roots against it, load coverage, detect the current test classes, read the red-test list, run the
 * configured strategy and drop coverage of deleted tests. Callers keep only what genuinely differs
 * between them - logging, the excludes-file format, and whether the new snapshot is staged
 * (Maven/Gradle, two-phase) or saved directly (CLI).
 */
package org.hyrts.next.core.select;

import org.hyrts.next.core.checksum.ClassFileParser;
import org.hyrts.next.core.checksum.ClassSummary;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.diff.ClasspathScanner;
import org.hyrts.next.core.diff.HybridLevelTransformer;
import org.hyrts.next.core.diff.LookupChangeComputer;
import org.hyrts.next.core.diff.VersionDiffEngine;
import org.hyrts.next.core.model.ChangeSet;
import org.hyrts.next.core.model.MethodChangeClassifier;
import org.hyrts.next.core.model.TestCoverage;
import org.hyrts.next.core.store.AuxiliaryGraphCache;
import org.hyrts.next.core.store.BinaryChecksumStore;
import org.hyrts.next.core.store.CoverageStore;
import org.hyrts.next.core.store.FailedTestStore;
import org.hyrts.next.core.store.FileCoverageStore;
import org.hyrts.next.core.store.StateDirectory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SelectionPipeline {

    /** Everything a caller logs or persists after selection. */
    public static final class Outcome {
        private final boolean firstRun;
        private final ChangeSet changeSet;
        private final Map<String, ClassSummary> newSnapshot;
        private final Set<String> failedTests;
        private final String strategyName;
        private final SelectionResult selection;

        private Outcome(boolean firstRun, ChangeSet changeSet, Map<String, ClassSummary> newSnapshot,
                        Set<String> failedTests, String strategyName, SelectionResult selection) {
            this.firstRun = firstRun;
            this.changeSet = changeSet;
            this.newSnapshot = newSnapshot;
            this.failedTests = failedTests;
            this.strategyName = strategyName;
            this.selection = selection;
        }

        public boolean firstRun() {
            return firstRun;
        }

        public ChangeSet changeSet() {
            return changeSet;
        }

        public Map<String, ClassSummary> newSnapshot() {
            return newSnapshot;
        }

        public Set<String> failedTests() {
            return failedTests;
        }

        public String strategyName() {
            return strategyName;
        }

        public SelectionResult selection() {
            return selection;
        }
    }

    private SelectionPipeline() {
    }

    /**
     * @param auxCache nullable
     */
    public static Outcome run(HyRtsConfig config, List<Path> diffRoots, List<Path> extraClasspathRoots,
                              AuxiliaryGraphCache auxCache) throws IOException {
        return run(config, diffRoots, Collections.<Path>emptyList(), extraClasspathRoots, auxCache);
    }

    /**
     * {@code supertypeRoots} are diffed like {@code diffRoots} but hold no test classes of this
     * module
     */
    public static Outcome run(HyRtsConfig config, List<Path> diffRoots, List<Path> supertypeRoots,
                              List<Path> extraClasspathRoots, AuxiliaryGraphCache auxCache) throws IOException {
        StateDirectory stateDirectory = new StateDirectory(config.stateDirectory());
        Map<String, ClassSummary> oldSnapshot =
                new BinaryChecksumStore(stateDirectory).load().orElse(Collections.emptyMap());
        boolean firstRun = oldSnapshot.isEmpty();

        VersionDiffEngine engine = new VersionDiffEngine(new ClasspathScanner(),
                new ClassFileParser(config.coverageLevel()), new MethodChangeClassifier(),
                new LookupChangeComputer(), new HybridLevelTransformer(), config, auxCache);
        List<Path> allDiffRoots = new ArrayList<>(diffRoots);
        allDiffRoots.addAll(supertypeRoots);
        VersionDiffEngine.Result diff = engine.diff(oldSnapshot, allDiffRoots, extraClasspathRoots);

        CoverageStore coverageStore = new FileCoverageStore(stateDirectory);
        Map<String, TestCoverage> testCoverage =
                firstRun ? Collections.<String, TestCoverage>emptyMap() : coverageStore.loadAll();
        Set<String> currentTestClasses = new TestClassDetector().detect(diffRoots, supertypeRoots);
        Set<String> failedTests = new FailedTestStore(stateDirectory).load();

        RtsStrategy strategy = RtsStrategyFactory.create(config);
        SelectionResult selection = strategy.select(diff.changeSet(), testCoverage, currentTestClasses,
                failedTests, config);

        coverageStore.removeObsolete(currentTestClasses);

        return new Outcome(firstRun, diff.changeSet(), diff.newSnapshot(), failedTests,
                config.rtsVariant() == null ? "HYRTS (default)" : config.rtsVariant().name(), selection);
    }
}
