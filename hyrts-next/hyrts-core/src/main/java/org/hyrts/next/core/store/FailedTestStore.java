/*
 * Persists the set of test classes that ran but FAILED and must stay always-selected until they
 * go green again.
 */
package org.hyrts.next.core.store;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public class FailedTestStore {

    private static final Logger log = LoggerFactory.getLogger(FailedTestStore.class);

    private final StateDirectory stateDirectory;

    public FailedTestStore(StateDirectory stateDirectory) {
        this.stateDirectory = stateDirectory;
    }

    /** The currently-red test classes. An empty set if the file is absent or unreadable. */
    public Set<String> load() {
        Path file = stateDirectory.failedTestsFile();
        if (!Files.isRegularFile(file)) {
            return new LinkedHashSet<>();
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            Set<String> failed = new LinkedHashSet<>();
            for (String line : lines) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) {
                    failed.add(trimmed);
                }
            }
            return failed;
        } catch (IOException e) {
            log.warn("failed to read failed-tests file {}, treating as no red tests", file, e);
            return new LinkedHashSet<>();
        }
    }

    /** Adds {@code testClassName} (failed) or removes it (passed). */
    public void update(String testClassName, boolean passed) throws IOException {
        stateDirectory.ensureExists();
        try (FileChannel channel = FileChannel.open(stateDirectory.failedTestsLockFile(),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = channel.lock()) {
            Set<String> failed = load();
            boolean changed = passed ? failed.remove(testClassName) : failed.add(testClassName);
            if (changed) {
                persist(failed);
            }
        }
    }

    /** Atomically replaces the failed-test list with {@code failed}. */
    public void persist(Set<String> failed) throws IOException {
        stateDirectory.ensureExists();
        Path target = stateDirectory.failedTestsFile();
        StringBuilder content = new StringBuilder();
        for (String className : new TreeSet<>(failed)) {
            content.append(className).append(System.lineSeparator());
        }
        Path tmp = Files.createTempFile(target.getParent(), "failed-tests", ".tmp");
        Files.write(tmp, content.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
