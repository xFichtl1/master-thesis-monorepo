/* Gradle Plugin<Project> entry point */
package org.hyrts.next.gradle;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.file.Directory;
import org.gradle.api.file.RegularFile;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.testing.Test;

import java.io.File;


public class HyRtsPlugin implements Plugin<Project> {

    static final String EXTENSION_NAME = "hyrts";
    static final String AGENT_GROUP = "org.hyrts.next";
    static final String AGENT_ARTIFACT = "hyrts-agent";
    static final String AGENT_VERSION = "0.1.0-SNAPSHOT";

    @Override
    public void apply(Project project) {
        HyRtsExtension ext = project.getExtensions().create(EXTENSION_NAME, HyRtsExtension.class);
        configureConventions(project, ext);

        Configuration agentConf = createAgentConfiguration(project);

        project.getTasks().register("hyrtsCleanState", HyRtsCleanTask.class, task -> {
            task.setDescription("Delete the HyRTS state directory, forcing a full retest on the next build.");
            task.setGroup("verification");
            task.getStateDir().set(ext.getStateDir());
            task.getSkip().set(ext.getSkip());
        });

        project.getTasks().withType(Test.class).all(testTask -> {
            String suffix = capitalize(testTask.getName());
            Provider<Directory> stateDir = stateDirFor(testTask.getName(), ext);
            Provider<RegularFile> timingFile = project.getLayout().file(timingFileFor(testTask.getName(), ext));

            TaskProvider<HyRtsSelectTask> selectTask =
                    project.getTasks().register("hyrtsSelect" + suffix, HyRtsSelectTask.class, task -> {
                        task.setDescription("Run HyRTS selection before '" + testTask.getName() + "'.");
                        task.setGroup("verification");
                        task.getExtension().set(ext);
                        task.getStateDir().set(stateDir);
                        task.getTimingFile().set(timingFile);
                    });

            TaskProvider<HyRtsFinalizeTask> finalizeTask =
                    project.getTasks().register("hyrtsFinalize" + suffix, HyRtsFinalizeTask.class, task -> {
                        task.setDescription("Commit HyRTS baseline after '" + testTask.getName() + "'.");
                        task.setGroup("verification");
                        task.getExtension().set(ext);
                        task.getStateDir().set(stateDir);
                        task.getTimingFile().set(timingFile);
                    });

            testTask.dependsOn(selectTask);
            testTask.finalizedBy(finalizeTask);

            TestTaskConfigurer.configure(testTask, ext, stateDir, agentConf, selectTask);
        });
    }

    static Provider<Directory> stateDirFor(String testTaskName, HyRtsExtension ext) {
        return "test".equals(testTaskName) ? ext.getStateDir() : ext.getStateDir().dir("tasks/" + testTaskName);
    }

    static Provider<File> timingFileFor(String testTaskName, HyRtsExtension ext) {
        return ext.getTimingFile().map(f -> {
            File file = f.getAsFile();
            if ("test".equals(testTaskName)) {
                return file;
            }
            String name = file.getName();
            int dot = name.lastIndexOf('.');
            String renamed = dot < 0 ? name + "-" + testTaskName
                    : name.substring(0, dot) + "-" + testTaskName + name.substring(dot);
            return new File(file.getParentFile(), renamed);
        });
    }

    private void configureConventions(Project project, HyRtsExtension ext) {
        ext.getExecutionMode().convention("ONLINE");
        ext.getHybridLevel().convention(java.util.Collections.emptyList());
        ext.getTraceLib().convention(false);
        ext.getTraceRTInfo().convention(true);
        ext.getDebug().convention(false);
        ext.getSkip().convention(false);
        ext.getIncludes().convention(java.util.Collections.emptyList());
        ext.getExcludes().convention(java.util.Collections.emptyList());

        ext.getStateDir().convention(project.getLayout().getProjectDirectory()
                .dir(".hyrts/unit"));
    }

    private Configuration createAgentConfiguration(Project project) {
        Configuration conf = project.getConfigurations().create("hyrtsAgent", c -> {
            c.setVisible(false);
            c.setCanBeConsumed(false);
            c.setTransitive(false);
            c.setDescription("The HyRTS agent shaded jar, resolved at task execution time.");
        });
        project.getDependencies().add(conf.getName(),
                AGENT_GROUP + ":" + AGENT_ARTIFACT + ":" + AGENT_VERSION);
        return conf;
    }

    private static String capitalize(String s) {
        if (s.isEmpty()) {
            return s;
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
