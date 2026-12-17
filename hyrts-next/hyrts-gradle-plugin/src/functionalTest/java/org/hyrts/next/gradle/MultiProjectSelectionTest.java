package org.hyrts.next.gradle;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MultiProjectSelectionTest extends FunctionalTestBase {

    private static final String LIB =
            "package com.example.lib;\n"
                    + "public class Lib {\n"
                    + "    public String greet() { return \"hi\"; }\n"
                    + "    public String bye() { return \"bye\"; }\n"
                    + "}\n";

    private static final String LIB_GREET_CHANGED =
            "package com.example.lib;\n"
                    + "public class Lib {\n"
                    + "    public String greet() { String r = \"hi\"; return r; }\n"
                    + "    public String bye() { return \"bye\"; }\n"
                    + "}\n";

    private static final String APP_USES_LIB_TEST =
            "package com.example.app;\n"
                    + "import com.example.lib.Lib;\n"
                    + "import org.junit.jupiter.api.Test;\n"
                    + "import static org.junit.jupiter.api.Assertions.assertEquals;\n"
                    + "public class AppUsesLibTest {\n"
                    + "    @Test void usesLib() { assertEquals(\"hi\", new Lib().greet()); }\n"
                    + "}\n";

    private static final String APP_INDEPENDENT_TEST =
            "package com.example.app;\n"
                    + "import org.junit.jupiter.api.Test;\n"
                    + "import static org.junit.jupiter.api.Assertions.assertEquals;\n"
                    + "public class AppIndependentTest {\n"
                    + "    @Test void independent() { assertEquals(2, 1 + 1); }\n"
                    + "}\n";

    private void scaffold() throws IOException {
        write("settings.gradle.kts",
                "rootProject.name = \"multi\"\n"
                        + "include(\":lib\", \":app\")\n");

        write("lib/build.gradle.kts",
                "plugins { java }\n"
                        + "repositories { mavenCentral() }\n");
        write("lib/src/main/java/com/example/lib/Lib.java", LIB);

        write("app/build.gradle.kts",
                "plugins {\n"
                        + "    java\n"
                        + "    id(\"org.hyrts.next\")\n"
                        + "}\n"
                        + "repositories {\n"
                        + "    mavenLocal()\n"
                        + "    mavenCentral()\n"
                        + "}\n"
                        + "dependencies {\n"
                        + "    implementation(project(\":lib\"))\n"
                        + "    testImplementation(platform(\"org.junit:junit-bom:5.12.2\"))\n"
                        + "    testImplementation(\"org.junit.jupiter:junit-jupiter\")\n"
                        + "    testRuntimeOnly(\"org.junit.platform:junit-platform-launcher\")\n"
                        + "}\n"
                        + "tasks.test { useJUnitPlatform() }\n");
        write("app/src/test/java/com/example/app/AppUsesLibTest.java", APP_USES_LIB_TEST);
        write("app/src/test/java/com/example/app/AppIndependentTest.java", APP_INDEPENDENT_TEST);
    }

    @Test
    void libChangeReselectsCoveringAppTest() throws IOException {
        scaffold();
        Path appState = stateDirOf("app");

        // Baseline: both :app tests run under the agent;
        run(":app:test");
        Coverage usesLib = coverageForIn(appState, "AppUsesLibTest");
        assertTrue(usesLib.methods.contains("com.example.lib.Lib#greet()Ljava/lang/String;"),
                "app's test should record coverage of the :lib method it calls, methods=" + usesLib.methods);

        // Change a :lib method that only AppUsesLibTest covers.
        write("lib/src/main/java/com/example/lib/Lib.java", LIB_GREET_CHANGED);
        run(":app:test");

        List<String> ex = excludesIn(appState);
        assertTrue(ex.contains("com.example.app.AppIndependentTest"),
                "the independent app test is unaffected and should be excluded, excludes=" + ex);
        assertFalse(ex.contains("com.example.app.AppUsesLibTest"),
                "the app test covering the changed :lib method must be re-selected, excludes=" + ex);
    }
}
