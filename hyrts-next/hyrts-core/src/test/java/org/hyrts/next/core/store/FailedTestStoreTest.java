package org.hyrts.next.core.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FailedTestStoreTest {

    @Test
    void loadReturnsEmptySetWhenFileAbsent(@TempDir Path buildOutputDir) {
        FailedTestStore store = new FailedTestStore(new StateDirectory(buildOutputDir));
        assertTrue(store.load().isEmpty());
    }

    @Test
    void persistThenLoadRoundTrips(@TempDir Path buildOutputDir) throws IOException {
        FailedTestStore store = new FailedTestStore(new StateDirectory(buildOutputDir));
        Set<String> failed = new LinkedHashSet<>(Arrays.asList("com.example.T3Test", "com.example.T5Test"));

        store.persist(failed);

        assertEquals(new HashSet<>(failed), store.load());
    }

    @Test
    void persistEmptySetClearsThePreviousList(@TempDir Path buildOutputDir) throws IOException {
        FailedTestStore store = new FailedTestStore(new StateDirectory(buildOutputDir));
        store.persist(Collections.singleton("com.example.T3Test"));

        store.persist(Collections.emptySet());

        assertTrue(store.load().isEmpty());
    }

    @Test
    void loadIgnoresBlankLinesAndTrimsWhitespace(@TempDir Path buildOutputDir) throws IOException {
        StateDirectory stateDirectory = new StateDirectory(buildOutputDir);
        stateDirectory.ensureExists();
        Files.write(stateDirectory.failedTestsFile(),
                ("\ncom.example.T3Test  \n\n  com.example.T5Test\n").getBytes(StandardCharsets.UTF_8));

        Set<String> loaded = new FailedTestStore(stateDirectory).load();

        assertEquals(new HashSet<>(Arrays.asList("com.example.T3Test", "com.example.T5Test")), loaded);
    }
}
