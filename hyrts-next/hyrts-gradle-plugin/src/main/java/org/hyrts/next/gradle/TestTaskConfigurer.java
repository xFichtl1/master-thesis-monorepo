/*
 * Applies HyRTS to each Test task:
 * adds '-javaagent:<agent.jar>=<AgentArgs>' via jvmArgs, and applies deselection via Test.filter
 */
package org.hyrts.next.gradle;

import org.gradle.api.Action;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.attributes.LibraryElements;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.testing.Test;
import org.hyrts.next.core.config.AgentArgs;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.store.StateDirectory;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class TestTaskConfigurer {

    private TestTaskConfigurer() {
    }

    static void configure(Test testTask, HyRtsExtension ext, Provider<Directory> stateDir,
                          Configuration agentConf, TaskProvider<HyRtsSelectTask> selectTask) {
        testTask.getProject().getPlugins().withType(JavaPlugin.class, javaPlugin -> {
            JavaPluginExtension javaExt = testTask.getProject()
                    .getExtensions().getByType(JavaPluginExtension.class);

            SourceSet mainSourceSet = javaExt.getSourceSets().getByName(SourceSet.MAIN_SOURCE_SET_NAME);
            SourceSet testSourceSet = javaExt.getSourceSets().getByName(SourceSet.TEST_SOURCE_SET_NAME);

            FileCollection mainClassesDirs = mainSourceSet.getOutput().getClassesDirs();

            Project project = testTask.getProject();
            Configuration testRuntime = project.getConfigurations()
                    .getByName(testSourceSet.getRuntimeClasspathConfigurationName());
            FileCollection depClassDirs = testRuntime.getIncoming().artifactView(view -> {
                view.componentFilter(id -> id instanceof ProjectComponentIdentifier);
                view.getAttributes().attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
                        project.getObjects().named(LibraryElements.class, LibraryElements.CLASSES));
            }).getFiles();
            FileCollection depJars = testRuntime.getIncoming().artifactView(view ->
                    view.componentFilter(id -> id instanceof ProjectComponentIdentifier)).getFiles();

            selectTask.configure(task -> {
                task.getClassesDirs().from(mainClassesDirs);
                task.getClassesDirs().from(depClassDirs);

                task.getTestClassesDirs().from(testTask.getTestClassesDirs());
                task.getExtraClasspathRoots().from(testTask.getClasspath());

                task.dependsOn(project.provider(() -> {
                    Set<Task> deps = new LinkedHashSet<>(testTask.getTaskDependencies().getDependencies(testTask));
                    deps.remove(task);
                    return deps;
                }));
            });

            Provider<String> agentArg = project.provider(() -> {
                if (ext.getSkip().get()) {
                    return null;
                }
                List<String> projectRoots = new ArrayList<>();
                for (File jar : depJars) {
                    projectRoots.add(jar.getAbsolutePath());
                }
                HyRtsConfig config = ConfigBuilder.buildConfig(ext, stateDir.get().getAsFile(), projectRoots);
                File agentJar = agentConf.getSingleFile();
                return "-javaagent:" + agentJar.getAbsolutePath() + "=" + AgentArgs.encode(config);
            });

            testTask.doFirst("hyrts-inject-agent", new Action<Task>() {
                @Override
                public void execute(Task task) {
                    if (ext.getSkip().get()) {
                        return;
                    }
                    String arg = agentArg.get();
                    if (arg != null) {
                        ((Test) task).jvmArgs(arg);
                    }
                    Path marker = new StateDirectory(stateDir.get().getAsFile().toPath()).testRunMarker();
                    try {
                        Files.createDirectories(marker.getParent());
                        Files.write(marker, new byte[0]);
                    } catch (IOException e) {
                        throw new RuntimeException("failed to write " + marker, e);
                    }
                }
            });

            testTask.doFirst("hyrts-apply-excludes", new Action<Task>() {
                @Override
                public void execute(Task task) {
                    if (ext.getSkip().get()) {
                        return;
                    }
                    HyRtsConfig config = ConfigBuilder.buildConfig(ext, stateDir.get().getAsFile());
                    StateDirectory stateDir = new StateDirectory(config.stateDirectory());
                    Path excludesFile = stateDir.excludesFile();
                    if (!Files.exists(excludesFile)) {
                        return;
                    }
                    List<String> excluded;
                    try {
                        excluded = Files.readAllLines(excludesFile, StandardCharsets.UTF_8);
                    } catch (IOException e) {
                        throw new RuntimeException("failed to read excludes file: " + excludesFile, e);
                    }
                    for (String className : excluded) {
                        String trimmed = className.trim();
                        if (!trimmed.isEmpty()) {
                            ((Test) task).getFilter().excludeTestsMatching(trimmed);
                        }
                    }
                }
            });
        });
    }
}
