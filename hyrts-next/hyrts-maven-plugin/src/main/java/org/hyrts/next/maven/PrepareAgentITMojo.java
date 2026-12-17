/*
 * Goal 'prepare-agent-integration': same as prepare-agent but targets the Failsafe argLine property and an
 * IT-scoped state directory, keeping unit-test and integration-test dependency baselines separate.
 */
package org.hyrts.next.maven;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import java.io.File;
import java.util.List;

@Mojo(name = "prepare-agent-integration", defaultPhase = LifecyclePhase.PRE_INTEGRATION_TEST, requiresProject = true)
public class PrepareAgentITMojo extends AbstractHyRtsMojo {

    @Parameter(property = "hyrts.it.propertyName", defaultValue = "failsafeArgLine")
    private String propertyName;

    @Parameter(property = "hyrts.it.stateDirectory", defaultValue = "${project.basedir}/.hyrts/integration")
    private File itStateDirectory;

    @Override
    protected File resolveStateDirectory() {
        return itStateDirectory;
    }

    @Override
    protected List<String> projectRoots() {
        List<String> roots = super.projectRoots();
        File jar = project().getArtifact().getFile();
        if (jar != null && jar.isFile()) {
            roots.add(jar.getAbsolutePath());
        }
        return roots;
    }

    @Override
    public void execute() throws MojoExecutionException {
        if (isSkip()) {
            getLog().info("hyrts:prepare-agent-integration skipped (hyrts.skip=true)");
            return;
        }

        prependAgentArg(propertyName);
    }
}
