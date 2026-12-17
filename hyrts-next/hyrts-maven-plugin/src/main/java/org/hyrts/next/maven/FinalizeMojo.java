/*
 * Goal 'finalize': commits the pending checksum snapshot and freshly dumped coverage as
 * the new committed baseline - but only after the test phase actually ran.
 * Two-phase commit step 2: an aborted or failed build leaves the old baseline intact, so the
 * next selection stays safe.
 */
package org.hyrts.next.maven;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.store.BinaryChecksumStore;
import org.hyrts.next.core.store.ChecksumStore;
import org.hyrts.next.core.store.CoverageStore;
import org.hyrts.next.core.store.FileCoverageStore;
import org.hyrts.next.core.store.StateDirectory;
import org.hyrts.next.core.store.TimingReport;

import java.io.IOException;

@Mojo(name = "finalize", defaultPhase = LifecyclePhase.VERIFY, requiresProject = true)
public class FinalizeMojo extends AbstractHyRtsMojo {

    @Override
    public void execute() throws MojoExecutionException {
        if (isSkip()) {
            getLog().info("hyrts:finalize skipped (hyrts.skip=true)");
            return;
        }

        long start = System.nanoTime();
        HyRtsConfig config = buildConfig();
        StateDirectory stateDirectory = new StateDirectory(config.stateDirectory());
        ChecksumStore checksumStore = new BinaryChecksumStore(stateDirectory);
        CoverageStore coverageStore = new FileCoverageStore(stateDirectory);

        try {
            int promoted = coverageStore.commitPending();
            getLog().info("committed " + promoted + " coverage record(s) to " + stateDirectory.coverageDir());

            boolean committed = checksumStore.commitPending();
            if (committed) {
                getLog().info("committed pending baseline to " + stateDirectory.checksumSnapshotFile());
            } else {
                getLog().info("no pending baseline to commit (hyrts:select did not run this build)");
            }
            if (timingFile() != null) {
                TimingReport.addFinalize(timingFile().toPath(), System.nanoTime() - start);
            }
        } catch (IOException e) {
            throw new MojoExecutionException("hyrts:finalize failed", e);
        }
    }
}
