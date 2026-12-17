/*
 * Base mojo holding the shared parameters (variant, hybridLevel, coverageLevel, mode, traceLib,
 * traceRTInfo, stateDirectory, skip) and the helpers that turn them into a HyRtsConfig.
 */
package org.hyrts.next.maven;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.hyrts.next.core.config.AgentArgs;
import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.config.ExecutionMode;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.config.RtsVariant;
import org.hyrts.next.core.util.HyRtsException;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public abstract class AbstractHyRtsMojo extends AbstractMojo {

    private static final String AGENT_GROUP_ID = "org.hyrts.next";
    private static final String AGENT_ARTIFACT_ID = "hyrts-agent";

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(defaultValue = "${session}", readonly = true, required = true)
    private MavenSession session;

    /** Injected by Maven with this plugin's own resolved dependency artifacts. */
    @Parameter(property = "plugin.artifacts", required = true, readonly = true)
    private List<Artifact> pluginArtifacts;

    @Parameter(property = "hyrts.skip", defaultValue = "false")
    private boolean skip;

    /** Unset runs plain HyRTS (RtsStrategyFactory); disable RTS with hyrts.skip, not via this. */
    @Parameter(property = "hyrts.rtsVariant")
    private String rtsVariant;

    @Parameter(property = "hyrts.coverageLevel")
    private String coverageLevel;

    @Parameter(property = "hyrts.executionMode", defaultValue = "ONLINE")
    private String executionMode;

    @Parameter(property = "hyrts.hybridLevel")
    private List<String> hybridLevel;

    @Parameter(property = "hyrts.traceLib", defaultValue = "false")
    private boolean traceLib;

    @Parameter(property = "hyrts.traceRTInfo", defaultValue = "true")
    private boolean traceRTInfo;

    @Parameter(property = "hyrts.debug", defaultValue = "false")
    private boolean debug;

    @Parameter(property = "hyrts.stateDirectory", defaultValue = "${project.basedir}/.hyrts/unit")
    private File stateDirectory;

    @Parameter(property = "hyrts.includes")
    private List<String> includes;

    @Parameter(property = "hyrts.excludes")
    private List<String> excludes;

    @Parameter(property = "hyrts.timingFile")
    private File timingFile;

    protected final MavenProject project() {
        return project;
    }

    protected final File timingFile() {
        return timingFile;
    }

    protected final boolean isSkip() {
        return skip;
    }

    /**
     * Hook for subclasses that need a state directory distinct from the shared {@code
     * hyrts.stateDirectory} parameter. Defaults to the plain {@link #stateDirectory} field.
     */
    protected File resolveStateDirectory() {
        return stateDirectory;
    }

    /**
     * Jars that hold the project's OWN code and must be instrumented despite traceLib=false.
     */
    protected List<String> projectRoots() {
        List<String> roots = new ArrayList<>();
        for (MavenProject upstream : upstreamReactorProjects()) {
            File jar = upstream.getArtifact().getFile();
            if (jar != null && jar.isFile()) {
                roots.add(jar.getAbsolutePath());
            }
        }
        return roots;
    }

    /**
     * Reactor modules this one depends on, transitively.
     */
    protected final List<MavenProject> upstreamReactorProjects() {
        return session.getProjectDependencyGraph().getUpstreamProjects(project, true);
    }

    /**
     * Puts the {@code -javaagent} argument in front of {@code propertyName} (argLine for Surefire,
     * failsafeArgLine for Failsafe) and publishes the JUnit 4 listener property.
     */
    protected final void prependAgentArg(String propertyName) throws MojoExecutionException {
        String javaagentArg = buildJavaagentArg(buildConfig());
        String existing = project.getProperties().getProperty(propertyName);
        String newValue = (existing == null || existing.trim().isEmpty())
                ? javaagentArg
                : javaagentArg + " " + existing;
        project.getProperties().setProperty(propertyName, newValue);
        getLog().info("prepared " + propertyName + ": " + newValue);

        SurefireIntegration.registerJUnit4Listener(project, getLog());
    }

    /**
     * Resolves the {@code hyrts-agent} shaded jar among this plugin's own dependencies and builds
     * the {@code -javaagent:<jar>=<AgentArgs>} argument for it.
     */
    private String buildJavaagentArg(HyRtsConfig config) throws MojoExecutionException {
        Artifact agentArtifact = findAgentArtifact();
        String agentArgs = AgentArgs.encode(config);
        return quoteIfNeeded("-javaagent:" + agentArtifact.getFile().getAbsolutePath() + "=" + agentArgs);
    }

    /**
     * Surefire/Failsafe split argLine on whitespace, so an agent jar or state dir path with a space
     * (e.g. "My Projects") would break the fork's command line. Quote the whole argument.
     */
    static String quoteIfNeeded(String arg) {
        return arg.indexOf(' ') >= 0 ? '"' + arg + '"' : arg;
    }

    private Artifact findAgentArtifact() throws MojoExecutionException {
        for (Artifact artifact : pluginArtifacts) {
            if (AGENT_GROUP_ID.equals(artifact.getGroupId())
                    && AGENT_ARTIFACT_ID.equals(artifact.getArtifactId())) {
                return artifact;
            }
        }
        throw new MojoExecutionException(
                "could not resolve " + AGENT_GROUP_ID + ":" + AGENT_ARTIFACT_ID
                        + " among this plugin's own dependencies");
    }

    protected final HyRtsConfig buildConfig() throws MojoExecutionException {
        try {
            HyRtsConfig.Builder builder = HyRtsConfig.builder()
                    .stateDirectory(resolveStateDirectory().toPath())
                    .executionMode(HyRtsConfig.parseEnum("executionMode", executionMode, ExecutionMode.class))
                    .traceLib(traceLib)
                    .traceRTInfo(traceRTInfo)
                    .debug(debug)
                    .includePatterns(includes == null ? Collections.emptyList() : includes)
                    .excludePatterns(excludes == null ? Collections.emptyList() : excludes)
                    .projectRoots(projectRoots());

            if (rtsVariant != null && !rtsVariant.trim().isEmpty()) {
                builder.rtsVariant(HyRtsConfig.parseEnum("rtsVariant", rtsVariant, RtsVariant.class));
            }
            if (coverageLevel != null && !coverageLevel.trim().isEmpty()) {
                builder.coverageLevel(HyRtsConfig.parseEnum("coverageLevel", coverageLevel, CoverageLevel.class));
            }
            if (hybridLevel != null && !hybridLevel.isEmpty()) {
                builder.hybridLevel(HyRtsConfig.parseHybridLevel(hybridLevel));
            }
            return builder.build();
        } catch (HyRtsException e) {
            throw new MojoExecutionException("invalid HyRTS configuration: " + e.getMessage(), e);
        }
    }
}
