package org.hyrts.next.gradle;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigurationCacheFunctionalTest extends FunctionalTestBase {

    @Test
    void selectionWorksWithTheConfigurationCache() throws IOException {
        scaffoldCalcProject("configuration-cache", null);

        run("test", "--configuration-cache"); // stores the cache, first run selects all
        assertEquals(2, coverageBins().size(), "coverage must be collected under the cache");

        run("test", "--configuration-cache"); // reuses the cache, nothing changed
        List<String> excluded = excludes();
        assertTrue(excluded.contains("com.example.itest.AddTest") && excluded.contains("com.example.itest.SubTest"),
                "unchanged rerun should exclude both, excludes=" + excluded);

        write("src/main/java/com/example/itest/Calc.java", CALC_ADD_SWAPPED);
        run("test", "--configuration-cache");
        Set<String> ran = executedTestClasses();
        assertTrue(ran.contains("com.example.itest.AddTest"), "executed=" + ran);
        assertFalse(ran.contains("com.example.itest.SubTest"), "executed=" + ran);
    }
}
