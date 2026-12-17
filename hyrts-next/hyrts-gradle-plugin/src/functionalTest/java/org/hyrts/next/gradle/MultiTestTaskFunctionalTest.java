package org.hyrts.next.gradle;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MultiTestTaskFunctionalTest extends FunctionalTestBase {

    private static final String TEST_B =
            "val testB by tasks.registering(Test::class) {\n"
                    + "    testClassesDirs = sourceSets[\"test\"].output.classesDirs\n"
                    + "    classpath = sourceSets[\"test\"].runtimeClasspath\n"
                    + "    useJUnitPlatform()\n"
                    + "}\n";

    @Test
    void secondTestTaskStillRunsTheAffectedTest() throws IOException {
        scaffoldCalcProject("multi-test-task", TEST_B);
        run("test", "testB");

        write("src/main/java/com/example/itest/Calc.java", CALC_ADD_SWAPPED);
        run("test", "testB");

        assertFalse(excludesIn(stateDir().resolve("tasks/testB")).contains("com.example.itest.AddTest"),
                "testB must not exclude the affected AddTest");
        assertTrue(Files.exists(projectDir.resolve("build/test-results/testB/TEST-com.example.itest.AddTest.xml")),
                "AddTest must have run on testB");
    }
}
