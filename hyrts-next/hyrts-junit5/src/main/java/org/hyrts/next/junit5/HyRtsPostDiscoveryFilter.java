/*
 * Opt-in (system-property-gated) JUnit Platform PostDiscoveryFilter that excludes deselected
 * test classes at discovery time by reading the plain-list excludes file. Fallback for launches
 * that bypass Surefire/Gradle filtering (IDEs).
 */
package org.hyrts.next.junit5;

import org.junit.platform.engine.FilterResult;
import org.junit.platform.engine.TestDescriptor;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.PostDiscoveryFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class HyRtsPostDiscoveryFilter implements PostDiscoveryFilter {

    public static final String EXCLUDES_FILE_PROPERTY = "hyrts.excludesFile";

    private static final FilterResult INCLUDED = FilterResult.included("hyrts: not deselected");

    private volatile Set<String> excluded;
    private volatile boolean loaded;

    @Override
    public FilterResult apply(TestDescriptor descriptor) {
        Set<String> deselected = deselected();
        if (deselected.isEmpty()) {
            return INCLUDED;
        }
        String testClass = resolveTestClassName(descriptor);
        if (testClass != null && deselected.contains(testClass)) {
            return FilterResult.excluded("hyrts: deselected by RTS");
        }
        return INCLUDED;
    }

    private Set<String> deselected() {
        if (!loaded) {
            synchronized (this) {
                if (!loaded) {
                    excluded = loadExcludes();
                    loaded = true;
                }
            }
        }
        return excluded;
    }

    private static Set<String> loadExcludes() {
        String path = System.getProperty(EXCLUDES_FILE_PROPERTY);
        if (path == null || path.trim().isEmpty()) {
            return Collections.emptySet();
        }
        Path file = Paths.get(path.trim());
        if (!Files.isRegularFile(file)) {
            return Collections.emptySet();
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            Set<String> names = new HashSet<>();
            for (String line : lines) {
                String name = toClassName(line.trim());
                if (!name.isEmpty()) {
                    names.add(name);
                }
            }
            return names;
        } catch (IOException | RuntimeException e) {
            // Fail-safe: an unreadable list must not deselect anything.
            return Collections.emptySet();
        }
    }

    /**
     * Accepts Gradle's plain dotted name and Maven's Surefire glob list formats
     */
    static String toClassName(String line) {
        String name = line.startsWith("**/") ? line.substring(3) : line;
        if (name.endsWith(".java")) {
            name = name.substring(0, name.length() - ".java".length());
        }
        return name.replace('/', '.');
    }

    /** The outermost class enclosing this descriptor (so a @Nested method keys by its top level). */
    private static String resolveTestClassName(TestDescriptor descriptor) {
        String outermost = null;
        for (TestDescriptor d = descriptor; d != null; d = d.getParent().orElse(null)) {
            String name = classNameOf(d);
            if (name != null) {
                outermost = name;
            }
        }
        return outermost;
    }

    /** The descriptor's own class name from a ClassSource or MethodSource, or null otherwise. */
    private static String classNameOf(TestDescriptor descriptor) {
        TestSource source = descriptor.getSource().orElse(null);
        if (source instanceof ClassSource) {
            return ((ClassSource) source).getClassName();
        }
        if (source instanceof MethodSource) {
            return ((MethodSource) source).getClassName();
        }
        return null;
    }
}
