package org.hyrts.next.gradle;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.model.TestCoverage;
import org.hyrts.next.core.store.FileCoverageStore;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

abstract class FunctionalTestBase {

    @TempDir
    Path projectDir;

    // project scaffolding

    void write(String relPath, String content) throws IOException {
        Path p = projectDir.resolve(relPath);
        Files.createDirectories(p.getParent());
        Files.write(p, content.getBytes(StandardCharsets.UTF_8));
    }

    void settings(String rootName) throws IOException {
        write("settings.gradle.kts", "rootProject.name = \"" + rootName + "\"\n");
    }

    void singleProjectBuildFile(String hyrtsBlock) throws IOException {
        write("build.gradle.kts",
                "plugins {\n"
                        + "    java\n"
                        + "    id(\"org.hyrts.next\")\n"
                        + "}\n"
                        + "repositories {\n"
                        + "    mavenLocal()\n"
                        + "    mavenCentral()\n"
                        + "}\n"
                        + "dependencies {\n"
                        + "    testImplementation(platform(\"org.junit:junit-bom:5.12.2\"))\n"
                        + "    testImplementation(\"org.junit.jupiter:junit-jupiter\")\n"
                        + "    testRuntimeOnly(\"org.junit.platform:junit-platform-launcher\")\n"
                        + "}\n"
                        + "tasks.test { useJUnitPlatform() }\n"
                        + (hyrtsBlock == null ? "" : hyrtsBlock + "\n"));
    }

    // Calc fixture: two production methods, two tests covering one each

    static final String CALC =
            "package com.example.itest;\n"
                    + "public class Calc {\n"
                    + "    public int add(int a, int b) { return a + b; }\n"
                    + "    public int sub(int a, int b) { return a - b; }\n"
                    + "}\n";

    static final String CALC_ADD_SWAPPED =
            "package com.example.itest;\n"
                    + "public class Calc {\n"
                    + "    public int add(int a, int b) { return b + a; }\n"
                    + "    public int sub(int a, int b) { return a - b; }\n"
                    + "}\n";

    static final String ADD_TEST =
            "package com.example.itest;\n"
                    + "import org.junit.jupiter.api.Test;\n"
                    + "import static org.junit.jupiter.api.Assertions.assertEquals;\n"
                    + "public class AddTest {\n"
                    + "    @Test void addsTwoNumbers() { assertEquals(5, new Calc().add(2, 3)); }\n"
                    + "}\n";

    static final String SUB_TEST =
            "package com.example.itest;\n"
                    + "import org.junit.jupiter.api.Test;\n"
                    + "import static org.junit.jupiter.api.Assertions.assertEquals;\n"
                    + "public class SubTest {\n"
                    + "    @Test void subtractsTwoNumbers() { assertEquals(1, new Calc().sub(3, 2)); }\n"
                    + "}\n";

    /** write the Calc fixture */
    void scaffoldCalcProject(String rootName, String hyrtsBlock) throws IOException {
        settings(rootName);
        singleProjectBuildFile(hyrtsBlock);
        write("src/main/java/com/example/itest/Calc.java", CALC);
        write("src/test/java/com/example/itest/AddTest.java", ADD_TEST);
        write("src/test/java/com/example/itest/SubTest.java", SUB_TEST);
    }

    // running

    BuildResult run(String... args) {
        return runner(args).build();
    }

    BuildResult runAndFail(String... args) {
        return runner(args).buildAndFail();
    }

    private GradleRunner runner(String... args) {
        List<String> a = new ArrayList<>(Arrays.asList(args));
        a.add("--stacktrace");
        return GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withPluginClasspath()
                .withArguments(a)
                .forwardOutput();
    }

    // HyRTS state inspection

    Path stateDir() {
        return stateDirOf("");
    }

    Path stateDirOf(String subprojectRelPath) {
        Path base = subprojectRelPath.isEmpty() ? projectDir : projectDir.resolve(subprojectRelPath);
        return base.resolve(".hyrts").resolve("unit");
    }

    List<String> excludes() throws IOException {
        return excludesIn(stateDir());
    }

    List<String> excludesIn(Path stateDir) throws IOException {
        Path f = stateDir.resolve("excludes.txt");
        if (!Files.exists(f)) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>();
        for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
            String t = line.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    List<Path> coverageBins() throws IOException {
        return coverageBinsIn(stateDir());
    }

    List<Path> coverageBinsIn(Path stateDir) throws IOException {
        Path dir = stateDir.resolve("coverage");
        if (!Files.isDirectory(dir)) {
            return Collections.emptyList();
        }
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.bin")) {
            for (Path p : ds) {
                out.add(p);
            }
        }
        return out;
    }

    /** Test classes that actually executed this build */
    Set<String> executedTestClasses() throws IOException {
        return executedTestClassesOf("");
    }

    Set<String> executedTestClassesOf(String subprojectRelPath) throws IOException {
        Path base = subprojectRelPath.isEmpty() ? projectDir : projectDir.resolve(subprojectRelPath);
        Path dir = base.resolve("build").resolve("test-results").resolve("test");
        Set<String> out = new LinkedHashSet<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "TEST-*.xml")) {
            for (Path p : ds) {
                String n = p.getFileName().toString();
                out.add(n.substring("TEST-".length(), n.length() - ".xml".length()));
            }
        }
        return out;
    }

    /** committed coverage record */
    Coverage coverageForIn(Path stateDir, String simpleName) throws IOException {
        for (Path bin : coverageBinsIn(stateDir)) {
            Coverage c = readCoverage(bin);
            if (c.testClass.contains(simpleName)) {
                return c;
            }
        }
        throw new AssertionError("no coverage record for " + simpleName + " in " + coverageBinsIn(stateDir));
    }

    Coverage coverageFor(String simpleName) throws IOException {
        return coverageForIn(stateDir(), simpleName);
    }

    static Coverage readCoverage(Path bin) throws IOException {
        TestCoverage c = FileCoverageStore.read(bin);
        if (c == null) {
            throw new IOException("not a readable HyRTS coverage record: " + bin);
        }
        Set<String> methods = new LinkedHashSet<>();
        for (MethodKey m : c.coveredMethods()) {
            methods.add(m.toString());
        }
        return new Coverage(c.testClassName(), new LinkedHashSet<>(c.coveredClasses()), methods);
    }

    static final class Coverage {
        final String testClass;
        final Set<String> classes;
        final Set<String> methods;

        Coverage(String testClass, Set<String> classes, Set<String> methods) {
            this.testClass = testClass;
            this.classes = classes;
            this.methods = methods;
        }
    }
}
