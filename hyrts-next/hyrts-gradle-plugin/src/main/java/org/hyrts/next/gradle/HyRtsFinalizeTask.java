/*
 * Commits the pending snapshot + coverage to the committed baseline after a completed test run
 * (two-phase commit step 2), mirroring the Maven FinalizeMojo including the
 * failed-tests-stay-selected rule.
 */
package org.hyrts.next.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.store.BinaryChecksumStore;
import org.hyrts.next.core.store.ChecksumStore;
import org.hyrts.next.core.store.CoverageStore;
import org.hyrts.next.core.store.FileCoverageStore;
import org.hyrts.next.core.store.StateDirectory;
import org.hyrts.next.core.store.TimingReport;

import java.io.IOException;
import java.nio.file.Files;

public abstract class HyRtsFinalizeTask extends DefaultTask {

    @Internal
    public abstract Property<HyRtsExtension> getExtension();

    @Internal
    public abstract DirectoryProperty getStateDir();

    @Internal
    public abstract RegularFileProperty getTimingFile();

    @TaskAction
    public void finalize_() throws IOException {
        HyRtsExtension ext = getExtension().get();
        if (ext.getSkip().get()) {
            getLogger().lifecycle("hyrtsFinalize skipped (hyrts.skip=true)");
            return;
        }

        long start = System.nanoTime();
        HyRtsConfig config = ConfigBuilder.buildConfig(ext, getStateDir().get().getAsFile());
        StateDirectory stateDirectory = new StateDirectory(config.stateDirectory());
        ChecksumStore checksumStore = new BinaryChecksumStore(stateDirectory);
        CoverageStore coverageStore = new FileCoverageStore(stateDirectory);

        if (!Files.exists(stateDirectory.testRunMarker())) {
            getLogger().lifecycle("hyrtsFinalize: the test task did not execute, nothing to commit");
            return;
        }

        int promoted = coverageStore.commitPending();
        getLogger().lifecycle("committed " + promoted + " coverage record(s) to " + stateDirectory.coverageDir());

        boolean committed = checksumStore.commitPending();
        if (committed) {
            getLogger().lifecycle("committed pending baseline to " + stateDirectory.checksumSnapshotFile());
        } else {
            getLogger().lifecycle("no pending baseline to commit (hyrtsSelect did not run this build)");
        }
        if (getTimingFile().isPresent()) {
            TimingReport.addFinalize(getTimingFile().get().getAsFile().toPath(), System.nanoTime() - start);
        }
    }
}
