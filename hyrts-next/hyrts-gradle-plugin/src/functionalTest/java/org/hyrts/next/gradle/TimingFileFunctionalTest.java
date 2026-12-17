package org.hyrts.next.gradle;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

class TimingFileFunctionalTest extends FunctionalTestBase {

    @Test
    void eachTestTaskGetsItsOwnTimingFile() throws IOException {
        scaffoldCalcProject("timing-file", "hyrts {\n    timingFile.set(layout.buildDirectory.file(\"hyrts-timing.json\"))\n}\n"
                + "val testB by tasks.registering(Test::class) {\n"
                + "    testClassesDirs = sourceSets[\"test\"].output.classesDirs\n"
                + "    classpath = sourceSets[\"test\"].runtimeClasspath\n"
                + "    useJUnitPlatform()\n"
                + "}");
        run("test", "testB");

        assertTimings("build/hyrts-timing.json");
        assertTimings("build/hyrts-timing-testB.json");
    }

    private void assertTimings(String relPath) throws IOException {
        String json = new String(Files.readAllBytes(projectDir.resolve(relPath)), StandardCharsets.UTF_8);
        for (String key : new String[] {"selectSeconds", "selectPipelineSeconds", "finalizeSeconds"}) {
            Matcher m = Pattern.compile("\"" + key + "\": ([0-9.]+)").matcher(json);
            assertTrue(m.find(), key + " missing in " + json);
            Double.parseDouble(m.group(1));
        }
    }
}
