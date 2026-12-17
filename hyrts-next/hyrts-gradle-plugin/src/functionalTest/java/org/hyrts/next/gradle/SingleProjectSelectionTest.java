package org.hyrts.next.gradle;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SingleProjectSelectionTest extends FunctionalTestBase {

    @Test
    void firstRunSelectsAll_thenExcludesAll_thenMethodChangeSelectsOnlyCoveringTest() throws IOException {
        scaffoldCalcProject("single-project-selection", null);

        // fresh baseline
        BuildResult r1 = run("test");
        assertEquals(TaskOutcome.SUCCESS, r1.task(":test").getOutcome(),
                "first run should execute the test task");
        assertTrue(excludes().isEmpty(),
                "first run should exclude nothing, got " + excludes());

        List<java.nio.file.Path> bins = coverageBins();
        assertEquals(2, bins.size(), "expected 2 committed coverage records, got " + bins);

        // Method-level precision
        Coverage add = coverageFor("AddTest");
        assertTrue(add.methods.contains("com.example.itest.Calc#add(II)I"),
                "AddTest should cover Calc.add, methods=" + add.methods);
        assertFalse(add.methods.contains("com.example.itest.Calc#sub(II)I"),
                "AddTest should not cover Calc.sub, methods=" + add.methods);

        // no source change. Both tests excluded
        run("test");
        List<String> ex2 = excludes();
        assertTrue(ex2.contains("com.example.itest.AddTest"), "run 2 excludes=" + ex2);
        assertTrue(ex2.contains("com.example.itest.SubTest"), "run 2 excludes=" + ex2);

        // change Calc.add's body only. Only AddTest is selected
        write("src/main/java/com/example/itest/Calc.java", CALC_ADD_SWAPPED);
        run("test");
        List<String> ex3 = excludes();
        assertTrue(ex3.contains("com.example.itest.SubTest"),
                "SubTest is unaffected and should be excluded, excludes=" + ex3);
        assertFalse(ex3.contains("com.example.itest.AddTest"),
                "AddTest covers the changed method and should be selected, excludes=" + ex3);
    }
}
