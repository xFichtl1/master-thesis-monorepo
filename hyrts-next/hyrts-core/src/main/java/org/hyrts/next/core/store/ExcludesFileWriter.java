/*
 * Renders the excluded test classes of a SelectionResult into (a) the Surefire/Failsafe
 * excludesFile format and (b) a plain newline-separated list consumed by the Gradle plugin and
 * the opt-in JUnit 5 PostDiscoveryFilter.
 */
package org.hyrts.next.core.store;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;

public class ExcludesFileWriter {

    public void writeSurefireExcludesFile(Path target, Set<String> excludedTestClasses) throws IOException {
        StringBuilder content = new StringBuilder();
        for (String className : new TreeSet<>(excludedTestClasses)) {
            content.append("**/").append(className.replace('.', '/')).append(".java").append(System.lineSeparator());
        }
        write(target, content.toString());
    }

    public void writePlainList(Path target, Set<String> excludedTestClasses) throws IOException {
        StringBuilder content = new StringBuilder();
        for (String className : new TreeSet<>(excludedTestClasses)) {
            content.append(className).append(System.lineSeparator());
        }
        write(target, content.toString());
    }

    private void write(Path target, String content) throws IOException {
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        Files.write(target, content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
