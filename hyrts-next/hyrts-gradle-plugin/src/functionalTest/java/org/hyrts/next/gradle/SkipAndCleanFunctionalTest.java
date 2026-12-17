package org.hyrts.next.gradle;

import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkipAndCleanFunctionalTest extends FunctionalTestBase {

    @Test
    void skipDisablesSelectionAndRunsEveryTest() throws IOException {
        scaffoldCalcProject("skip-project", "hyrts {\n    skip.set(true)\n}");

        assertEquals(TaskOutcome.SUCCESS, run("test").task(":test").getOutcome(),
                "the test task should still run when hyrts is skipped");

        // No selection happened: no excludes file, and (no agent) no coverage was collected.
        assertFalse(Files.exists(stateDir().resolve("excludes.txt")),
                "skip should write no excludes file");
        assertTrue(coverageBins().isEmpty(),
                "skip should collect no coverage, got " + coverageBins());

        // Both test classes actually executed - selection did not silently exclude anything.
        Set<String> ran = executedTestClasses();
        assertTrue(ran.contains("com.example.itest.AddTest"), "executed=" + ran);
        assertTrue(ran.contains("com.example.itest.SubTest"), "executed=" + ran);
    }

    @Test
    void cleanStateForcesRetestAll() throws IOException {
        scaffoldCalcProject("clean-project", null);

        // Establish a baseline
        run("test");
        run("test");
        List<String> excludedAfterBaseline = excludes();
        assertTrue(excludedAfterBaseline.contains("com.example.itest.AddTest")
                        && excludedAfterBaseline.contains("com.example.itest.SubTest"),
                "baseline should make both tests excludable, got " + excludedAfterBaseline);
        assertTrue(Files.exists(stateDir().resolve("checksum.bin")), "baseline checksum should exist");

        // Wipe the state, next selection must treat everything as new again
        run("hyrtsCleanState");
        assertFalse(Files.exists(stateDir()), "clean-state should delete the whole state dir");

        run("test");
        assertTrue(excludes().isEmpty(),
                "after clean-state the next run should select all (exclude nothing), got " + excludes());
    }
}
