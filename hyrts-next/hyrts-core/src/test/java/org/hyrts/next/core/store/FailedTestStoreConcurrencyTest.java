package org.hyrts.next.core.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FailedTestStoreConcurrencyTest {

    private static final int PROCESSES = 4;
    private static final int FAILURES_EACH = 25;

    @Test
    void concurrentProcessesLoseNoFailures(@TempDir Path stateDir) throws Exception {
        String java = Paths.get(System.getProperty("java.home"), "bin", "java").toString();
        List<Process> processes = new ArrayList<>();
        for (int p = 0; p < PROCESSES; p++) {
            processes.add(new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
                    Recorder.class.getName(), stateDir.toString(), "P" + p)
                    .redirectErrorStream(true).redirectOutput(new File(stateDir.toFile(), "log" + p))
                    .start());
        }
        for (Process process : processes) {
            assertEquals(0, process.waitFor());
        }
        assertEquals(PROCESSES * FAILURES_EACH, new FailedTestStore(new StateDirectory(stateDir)).load().size());
    }

    /** One "test JVM" records its own failing classes as fast as it can */
    public static final class Recorder {
        public static void main(String[] args) throws Exception {
            FailedTestStore store = new FailedTestStore(new StateDirectory(Paths.get(args[0])));
            for (int i = 0; i < FAILURES_EACH; i++) {
                store.update(args[1] + ".T" + i, false);
            }
        }
    }
}
