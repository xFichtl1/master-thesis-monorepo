package org.hyrts.next.core.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TimingReportTest {

    @TempDir
    Path tmp;

    @Test
    void selectOverwritesAndFinalizeMerges() throws Exception {
        Path file = tmp.resolve("sub/timing.json");
        TimingReport.addFinalize(file, 9_000_000_000L);
        TimingReport.writeSelect(file, 1_500_000_000L, 1_250_000L);
        TimingReport.addFinalize(file, 42_000_000L);
        TimingReport.addFinalize(file, 43_000_000L); // re-run replaces, never duplicates

        assertEquals("{\n"
                + "  \"selectSeconds\": 1.500000,\n"
                + "  \"selectPipelineSeconds\": 0.001250,\n"
                + "  \"finalizeSeconds\": 0.043000\n"
                + "}\n", new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }
}
