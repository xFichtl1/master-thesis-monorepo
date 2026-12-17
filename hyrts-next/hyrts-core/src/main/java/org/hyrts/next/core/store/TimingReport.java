/*
 * PURPOSE
 * Writes the opt-in timing file (Maven `timingFile` / Gradle `hyrts { timingFile }`) used to
 * compare HyRTS's selection cost against other RTS tools.
 */
package org.hyrts.next.core.store;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TimingReport {

    private static final Pattern ENTRY = Pattern.compile("\"(\\w+)\"\\s*:\\s*([-0-9.eE+]+)");

    private TimingReport() {
    }

    public static void writeSelect(Path file, long selectNanos, long pipelineNanos) throws IOException {
        Map<String, Long> entries = new LinkedHashMap<>();
        entries.put("selectSeconds", selectNanos);
        entries.put("selectPipelineSeconds", pipelineNanos);
        write(file, entries, new LinkedHashMap<>());
    }

    public static void addFinalize(Path file, long finalizeNanos) throws IOException {
        Map<String, String> existing = new LinkedHashMap<>();
        if (Files.exists(file)) {
            Matcher m = ENTRY.matcher(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            while (m.find()) {
                existing.put(m.group(1), m.group(2));
            }
        }
        existing.remove("finalizeSeconds");
        Map<String, Long> entries = new LinkedHashMap<>();
        entries.put("finalizeSeconds", finalizeNanos);
        write(file, entries, existing);
    }

    private static void write(Path file, Map<String, Long> nanos, Map<String, String> keep) throws IOException {
        Map<String, String> all = new LinkedHashMap<>(keep);
        for (Map.Entry<String, Long> e : nanos.entrySet()) {
            all.put(e.getKey(), String.format(Locale.ROOT, "%.6f", e.getValue() / 1e9));
        }
        StringBuilder json = new StringBuilder("{\n");
        for (Iterator<Map.Entry<String, String>> it = all.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, String> e = it.next();
            json.append("  \"").append(e.getKey()).append("\": ").append(e.getValue())
                    .append(it.hasNext() ? ",\n" : "\n");
        }
        json.append("}\n");
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.write(file, json.toString().getBytes(StandardCharsets.UTF_8));
    }
}
