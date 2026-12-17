/*
 * Goal 'prepare-agent': locates the hyrts-agent artifact among the plugin's own dependencies
 * and prepends '-javaagent:<agent.jar>=<AgentArgs>' to the 'argLine' user property
 */
package org.hyrts.next.maven;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

@Mojo(name = "prepare-agent", defaultPhase = LifecyclePhase.INITIALIZE, requiresProject = true)
public class PrepareAgentMojo extends AbstractHyRtsMojo {

    @Parameter(property = "hyrts.propertyName", defaultValue = "argLine")
    private String propertyName;

    @Override
    public void execute() throws MojoExecutionException {
        if (isSkip()) {
            getLog().info("hyrts:prepare-agent skipped (hyrts.skip=true)");
            return;
        }

        prependAgentArg(propertyName);
    }
}
