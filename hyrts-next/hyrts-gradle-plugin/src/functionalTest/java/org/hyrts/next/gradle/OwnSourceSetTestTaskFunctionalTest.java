package org.hyrts.next.gradle;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnSourceSetTestTaskFunctionalTest extends FunctionalTestBase {

    private static final String OTHER_TEST =
            "val other by sourceSets.creating {\n"
                    + "    compileClasspath += sourceSets.main.get().output\n"
                    + "    runtimeClasspath += sourceSets.main.get().output\n"
                    + "}\n"
                    + "configurations[\"otherImplementation\"].extendsFrom(configurations.testImplementation.get())\n"
                    + "configurations[\"otherRuntimeOnly\"].extendsFrom(configurations.testRuntimeOnly.get())\n"
                    + "val extraJar by tasks.registering(Jar::class) {\n"
                    + "    archiveFileName = \"extra.jar\"\n"
                    + "    destinationDirectory = layout.buildDirectory.dir(\"extra\")\n"
                    + "}\n"
                    + "val otherTest by tasks.registering(Test::class) {\n"
                    + "    testClassesDirs = other.output.classesDirs\n"
                    + "    classpath = other.runtimeClasspath + files(\"build/extra/extra.jar\")\n"
                    + "    dependsOn(extraJar)\n"
                    + "    useJUnitPlatform()\n"
                    + "}\n";

    @Test
    void selectsAmongTheTasksOwnTests() throws IOException {
        settings("own-source-set");
        singleProjectBuildFile(OTHER_TEST);
        write("src/main/java/com/example/itest/Calc.java", CALC);
        write("src/other/java/com/example/itest/AddTest.java", ADD_TEST);
        write("src/other/java/com/example/itest/SubTest.java", SUB_TEST);
        run("otherTest");

        write("src/main/java/com/example/itest/Calc.java", CALC_ADD_SWAPPED);
        run("otherTest");

        assertEquals(java.util.Collections.singletonList("com.example.itest.SubTest"),
                excludesIn(stateDir().resolve("tasks/otherTest")), "otherTest must exclude only SubTest");
        assertTrue(Files.exists(projectDir.resolve("build/test-results/otherTest/TEST-com.example.itest.AddTest.xml")),
                "AddTest must have run on otherTest");
    }
}
