/*
 * Goal 'select': loads the committed baseline via ChecksumStore,
 * runs VersionDiffEngine + RtsStrategyFactory/RtsStrategy over the module's compiled classes,
 * writes the excludes file via ExcludesFileWriter, points Surefire at it, and stages the NEW
 * checksum snapshot into the pending area.
 */
package org.hyrts.next.maven;

import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;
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
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Mojo(name = "select", defaultPhase = LifecyclePhase.PROCESS_TEST_CLASSES, requiresProject = true,
        requiresDependencyResolution = ResolutionScope.TEST)
public class SelectMojo extends AbstractHyRtsMojo {

    @Parameter(defaultValue = "${project.build.outputDirectory}", required = true, readonly = true)
    private File classesDirectory;

    @Parameter(defaultValue = "${project.build.testOutputDirectory}", required = true, readonly = true)
    private File testClassesDirectory;

    /** User property Surefire/Failsafe's own excludesFile config should reference. */
    @Parameter(property = "hyrts.excludesFilePropertyName", defaultValue = "surefire.excludesFile")
    private String excludesFilePropertyName;

    @Override
    public void execute() throws MojoExecutionException {
        if (isSkip()) {
            getLog().info("hyrts:select skipped (hyrts.skip=true)");
            return;
        }

        try {
            doExecute();
        } catch (IOException e) {
            throw new MojoExecutionException("hyrts:select failed", e);
        }
    }

    private void doExecute() throws IOException, MojoExecutionException {
        long start = System.nanoTime();
        HyRtsConfig config = buildConfig();
        StateDirectory stateDirectory = new StateDirectory(config.stateDirectory());

        Path classesDir = classesDirectory.toPath().toAbsolutePath().normalize();
        Path testClassesDir = testClassesDirectory.toPath().toAbsolutePath().normalize();
        List<Path> testClasspath = testClasspath();
        List<Path> diffRoots = new ArrayList<>(Arrays.asList(classesDir, testClassesDir));
        Set<Path> notExtra = new HashSet<>(diffRoots);
        // Reactor siblings on the test classpath are this module's own code
        for (MavenProject upstream : upstreamReactorProjects()) {
            Path outputDir = Paths.get(upstream.getBuild().getOutputDirectory()).toAbsolutePath().normalize();
            File jar = upstream.getArtifact().getFile();
            Path jarPath = jar == null ? null : jar.toPath().toAbsolutePath().normalize();
            if (testClasspath.contains(outputDir) || (jarPath != null && testClasspath.contains(jarPath))) {
                diffRoots.add(outputDir);
                notExtra.add(outputDir);
                notExtra.add(jarPath);
            }
        }
        // A sibling's test classes on the classpath (a test-jar dependency) hold the bases that tests
        // here inherit their @Test methods from
        List<Path> supertypeRoots = new ArrayList<>();
        for (MavenProject upstream : upstreamReactorProjects()) {
            Path testOutputDir = Paths.get(upstream.getBuild().getTestOutputDirectory()).toAbsolutePath().normalize();
            if (testClasspath.contains(testOutputDir)) {
                supertypeRoots.add(testOutputDir);
                notExtra.add(testOutputDir);
            }
        }
        List<Path> extraClasspathRoots = new ArrayList<>(testClasspath);
        extraClasspathRoots.removeAll(notExtra);

        long pipelineStart = System.nanoTime();
        SelectionPipeline.Outcome outcome = SelectionPipeline.run(config, diffRoots, supertypeRoots,
                extraClasspathRoots, new AuxiliaryGraphCache(stateDirectory));
        long pipelineNanos = System.nanoTime() - pipelineStart;
        SelectionResult selectionResult = outcome.selection();

        getLog().info("select " + diffRoots + (supertypeRoots.isEmpty() ? "" : " + test bases " + supertypeRoots)
                + " (baseline: "
                + (outcome.firstRun() ? "none, first run" : stateDirectory.checksumSnapshotFile()) + ") : "
                + outcome.changeSet().summary());
        if (!outcome.failedTests().isEmpty()) {
            getLog().info("carrying over " + outcome.failedTests().size() + " still-red test class(es): "
                    + outcome.failedTests());
        }
        getLog().info("selection (" + outcome.strategyName() + ") : " + selectionResult.summary());
        getLog().info("  selected : " + selectionResult.selectedTests());
        getLog().info("  excluded : " + selectionResult.excludedTests());
        getLog().info("  new      : " + selectionResult.newTests());

        Path excludesFile = stateDirectory.excludesFile();
        new ExcludesFileWriter().writeSurefireExcludesFile(excludesFile, selectionResult.excludedTests());
        project().getProperties().setProperty(excludesFilePropertyName, excludesFile.toString());
        getLog().info("prepared " + excludesFilePropertyName + ": " + excludesFile);

        // Clear any coverage a prior aborted build staged but never committed
        new FileCoverageStore(stateDirectory).discardPending();
        // finalize forgets the old coverage of any of these that does not run (see commitPending)
        new ExcludesFileWriter().writePlainList(stateDirectory.pendingSelectedTestsFile(),
                selectionResult.selectedTests());

        new BinaryChecksumStore(stateDirectory).stagePending(outcome.newSnapshot());
        getLog().info("staged pending baseline (" + outcome.newSnapshot().size() + " classes) to "
                + stateDirectory.pendingChecksumSnapshotFile() + " - hyrts:finalize commits it");

        if (timingFile() != null) {
            TimingReport.writeSelect(timingFile().toPath(), System.nanoTime() - start, pipelineNanos);
        }
    }

    private List<Path> testClasspath() throws MojoExecutionException {
        List<String> elements;
        try {
            elements = project().getTestClasspathElements();
        } catch (DependencyResolutionRequiredException e) {
            throw new MojoExecutionException(
                    "failed to resolve test classpath elements for inheritance-graph scanning", e);
        }
        List<Path> paths = new ArrayList<>();
        for (String element : elements) {
            paths.add(Paths.get(element).toAbsolutePath().normalize());
        }
        return paths;
    }
}
