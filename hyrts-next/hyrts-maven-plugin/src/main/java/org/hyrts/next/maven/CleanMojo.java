/*
 * Goal 'clean-state': deletes the module's HyRTS state directory (committed + pending), forcing
 * a full retest-all with fresh coverage collection on the next build.
 */
package org.hyrts.next.maven;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.store.StateDirectory;

import java.io.IOException;

@Mojo(name = "clean-state", requiresProject = true)
public class CleanMojo extends AbstractHyRtsMojo {

    @Override
    public void execute() throws MojoExecutionException {
        if (isSkip()) {
            getLog().info("hyrts:clean-state skipped (hyrts.skip=true)");
            return;
        }

        HyRtsConfig config = buildConfig();
        StateDirectory stateDirectory = new StateDirectory(config.stateDirectory());

        try {
            boolean deleted = stateDirectory.deleteAll();
            if (deleted) {
                getLog().info("deleted HyRTS state directory - the next build will retest all");
            } else {
                getLog().info("no HyRTS state directory to delete (nothing to clean)");
            }
        } catch (IOException e) {
            throw new MojoExecutionException("hyrts:clean-state failed", e);
        }
    }
}
