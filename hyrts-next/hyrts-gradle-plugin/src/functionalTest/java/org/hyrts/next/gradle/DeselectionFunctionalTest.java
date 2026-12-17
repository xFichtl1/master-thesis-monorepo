package org.hyrts.next.gradle;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeselectionFunctionalTest extends FunctionalTestBase {

    private static final String MARKER =
            "package com.example.itest;\n"
                    + "public final class Marker {\n"
                    + "    public static void record(String name) {\n"
                    + "        try {\n"
                    + "            java.nio.file.Files.write(\n"
                    + "                java.nio.file.Paths.get(System.getProperty(\"hyrts.marker\")),\n"
                    + "                (name + \"\\n\").getBytes(java.nio.charset.StandardCharsets.UTF_8),\n"
                    + "                java.nio.file.StandardOpenOption.CREATE,\n"
                    + "                java.nio.file.StandardOpenOption.APPEND);\n"
                    + "        } catch (Exception e) { throw new RuntimeException(e); }\n"
                    + "    }\n"
                    + "}\n";

    private static final String ADD_TEST =
            "package com.example.itest;\n"
                    + "import org.junit.jupiter.api.Test;\n"
                    + "import static org.junit.jupiter.api.Assertions.assertEquals;\n"
                    + "public class AddTest {\n"
                    + "    static { Marker.record(\"AddTest\"); }\n"
                    + "    @Test void addsTwoNumbers() { assertEquals(5, new Calc().add(2, 3)); }\n"
                    + "}\n";

    private static final String SUB_TEST =
            "package com.example.itest;\n"
                    + "import org.junit.jupiter.api.Test;\n"
                    + "import static org.junit.jupiter.api.Assertions.assertEquals;\n"
                    + "public class SubTest {\n"
                    + "    static { Marker.record(\"SubTest\"); }\n"
                    + "    @Test void subtractsTwoNumbers() { assertEquals(1, new Calc().sub(3, 2)); }\n"
                    + "}\n";

    @Test
    void deselectedTestDoesNotExecute() throws IOException {
        settings("deselection-project");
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
                        + "tasks.test {\n"
                        + "    useJUnitPlatform()\n"
                        + "    systemProperty(\"hyrts.marker\", file(\"markers.txt\").absolutePath)\n"
                        + "}\n");
        write("src/main/java/com/example/itest/Calc.java", CALC);
        write("src/test/java/com/example/itest/Marker.java", MARKER);
        write("src/test/java/com/example/itest/AddTest.java", ADD_TEST);
        write("src/test/java/com/example/itest/SubTest.java", SUB_TEST);

        // Baseline: both selected -> both run -> both markers recorded
        run("test");
        List<String> baselineMarks = markers();
        assertTrue(baselineMarks.contains("AddTest") && baselineMarks.contains("SubTest"),
                "baseline run should execute both tests, markers=" + baselineMarks);

        // reset the marker, then change Calc.add's body
        Files.deleteIfExists(projectDir.resolve("markers.txt"));
        write("src/main/java/com/example/itest/Calc.java", CALC_ADD_SWAPPED);
        run("test");

        // deselected SubTest did not execute (no JUnit result file for it)
        Set<String> ran = executedTestClasses();
        assertTrue(ran.contains("com.example.itest.AddTest"), "AddTest should run, executed=" + ran);
        assertFalse(ran.contains("com.example.itest.SubTest"),
                "SubTest is deselected and must not execute, executed=" + ran);

        // deselected class is never even loaded/initialized.
        List<String> changeMarks = markers();
        assertTrue(changeMarks.contains("AddTest"), "AddTest should have run, markers=" + changeMarks);
        assertFalse(changeMarks.contains("SubTest"),
                "deselected SubTest should never be class-loaded, markers=" + changeMarks);
    }

    private List<String> markers() throws IOException {
        Path f = projectDir.resolve("markers.txt");
        if (!Files.exists(f)) {
            return Collections.emptyList();
        }
        return Files.readAllLines(f, StandardCharsets.UTF_8);
    }
}
