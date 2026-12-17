/*
 * Task running diff + selection via hyrts-core before the Test task: loads the baseline,
 * computes the ChangeSet from the compiled class dirs, writes the excludes list, stages the
 * pending snapshot. Declares class dirs + state dir as inputs/outputs for correct up-to-date
 * and configuration-cache behavior.
 */
package org.hyrts.next.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.select.SelectionPipeline;
import org.hyrts.next.core.select.SelectionResult;
import org.hyrts.next.core.store.AuxiliaryGraphCache;
import org.hyrts.next.core.store.BinaryChecksumStore;
import org.hyrts.next.core.store.ExcludesFileWriter;
import org.hyrts.next.core.store.FileCoverageStore;
import org.hyrts.next.core.store.StateDirectory;
import org.hyrts.next.core.store.TimingReport;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public abstract class HyRtsSelectTask extends DefaultTask {

    @Internal
    public abstract Property<HyRtsExtension> getExtension();

    @Internal
    public abstract DirectoryProperty getStateDir();

    @Internal
    public abstract RegularFileProperty getTimingFile();

    @Classpath
    public abstract ConfigurableFileCollection getClassesDirs();

    @Classpath
    public abstract ConfigurableFileCollection getTestClassesDirs();

    @Classpath
    public abstract ConfigurableFileCollection getExtraClasspathRoots();

    @TaskAction
    public void select() throws IOException {
        HyRtsExtension ext = getExtension().get();
        if (ext.getSkip().get()) {
            getLogger().lifecycle("hyrtsSelect skipped (hyrts.skip=true)");
            return;
        }

        long start = System.nanoTime();
        HyRtsConfig config = ConfigBuilder.buildConfig(ext, getStateDir().get().getAsFile());
        StateDirectory stateDirectory = new StateDirectory(config.stateDirectory());

        List<Path> diffRoots = new ArrayList<>();
        for (File dir : getClassesDirs()) {
            diffRoots.add(dir.toPath().toAbsolutePath().normalize());
        }
        for (File dir : getTestClassesDirs()) {
            diffRoots.add(dir.toPath().toAbsolutePath().normalize());
        }

        Set<Path> diffRootSet = new HashSet<>(diffRoots);
        List<Path> extraRoots = new ArrayList<>();
        for (File f : getExtraClasspathRoots()) {
            Path p = f.toPath().toAbsolutePath().normalize();
            if (!diffRootSet.contains(p)) {
                extraRoots.add(p);
            }
        }

        long pipelineStart = System.nanoTime();
        SelectionPipeline.Outcome outcome = SelectionPipeline.run(config, diffRoots, extraRoots,
                new AuxiliaryGraphCache(stateDirectory));
        long pipelineNanos = System.nanoTime() - pipelineStart;
        SelectionResult selectionResult = outcome.selection();

        getLogger().lifecycle("select " + diffRoots + " (baseline: "
                + (outcome.firstRun() ? "none, first run" : stateDirectory.checksumSnapshotFile()) + ") : "
                + outcome.changeSet().summary());
        if (!outcome.failedTests().isEmpty()) {
            getLogger().lifecycle("carrying over " + outcome.failedTests().size()
                    + " still-red test class(es): " + outcome.failedTests());
        }
        getLogger().lifecycle("selection (" + outcome.strategyName() + ") : " + selectionResult.summary());
        getLogger().lifecycle("  selected : " + selectionResult.selectedTests());
        getLogger().lifecycle("  excluded : " + selectionResult.excludedTests());
        getLogger().lifecycle("  new      : " + selectionResult.newTests());

        Path excludesFile = stateDirectory.excludesFile();
        new ExcludesFileWriter().writePlainList(excludesFile, selectionResult.excludedTests());

        // Clear any coverage a prior aborted build staged but never committed
        new FileCoverageStore(stateDirectory).discardPending();
        new ExcludesFileWriter().writePlainList(stateDirectory.pendingSelectedTestsFile(),
                selectionResult.selectedTests());

        new BinaryChecksumStore(stateDirectory).stagePending(outcome.newSnapshot());
        getLogger().lifecycle("staged pending baseline (" + outcome.newSnapshot().size()
                + " classes) to " + stateDirectory.pendingChecksumSnapshotFile()
                + " - hyrtsFinalize commits it");

        if (getTimingFile().isPresent()) {
            TimingReport.writeSelect(getTimingFile().get().getAsFile().toPath(),
                    System.nanoTime() - start, pipelineNanos);
        }
    }
}
