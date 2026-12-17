package org.hyrts.next.junit5;

import org.hyrts.next.junit5.fixture.FixtureBarTest;
import org.hyrts.next.junit5.fixture.FixtureFooTest;
import org.hyrts.next.junit5.fixture.FixtureNestedTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

class HyRtsPostDiscoveryFilterTest {

    @AfterEach
    void clearProperty() {
        System.clearProperty(HyRtsPostDiscoveryFilter.EXCLUDES_FILE_PROPERTY);
    }

    @Test
    void unsetPropertyIncludesEverything() {
        Set<String> classes = discover(FixtureFooTest.class, FixtureBarTest.class);
        assertTrue(classes.contains(FixtureFooTest.class.getName()));
        assertTrue(classes.contains(FixtureBarTest.class.getName()));
    }

    @Test
    void excludesListedClassAndKeepsOthers(@org.junit.jupiter.api.io.TempDir Path dir) throws IOException {
        writeExcludes(dir, FixtureFooTest.class.getName());

        Set<String> classes = discover(FixtureFooTest.class, FixtureBarTest.class);

        assertFalse(classes.contains(FixtureFooTest.class.getName()), "deselected class must be gone");
        assertTrue(classes.contains(FixtureBarTest.class.getName()), "other class must remain");
    }

    /** Maven's select writes only the Surefire glob form. The IDE filter must read it too. */
    @Test
    void readsMavenSurefireGlobForm(@org.junit.jupiter.api.io.TempDir Path dir) throws IOException {
        writeExcludes(dir, "**/" + FixtureFooTest.class.getName().replace('.', '/') + ".java");

        Set<String> classes = discover(FixtureFooTest.class, FixtureBarTest.class);

        assertFalse(classes.contains(FixtureFooTest.class.getName()), "deselected class must be gone");
        assertTrue(classes.contains(FixtureBarTest.class.getName()), "other class must remain");
    }

    /** Excluding the top-level class must also prune its @Nested methods. */
    @Test
    void excludingTopLevelClassPrunesNestedTests(@org.junit.jupiter.api.io.TempDir Path dir) throws IOException {
        writeExcludes(dir, FixtureNestedTest.class.getName());

        Set<String> classes = discover(FixtureNestedTest.class, FixtureBarTest.class);

        assertFalse(classes.contains(FixtureNestedTest.class.getName()));
        assertFalse(classes.contains(FixtureNestedTest.class.getName() + "$Inner"), "@Nested must fold in");
        assertTrue(classes.contains(FixtureBarTest.class.getName()));
    }

    private void writeExcludes(Path dir, String... classNames) throws IOException {
        Path file = dir.resolve("excludes.txt");
        Files.write(file, String.join("\n", classNames).getBytes(StandardCharsets.UTF_8));
        System.setProperty(HyRtsPostDiscoveryFilter.EXCLUDES_FILE_PROPERTY, file.toString());
    }

    /** Class names still reachable in the discovered plan (from ClassSource or MethodSource). */
    private static Set<String> discover(Class<?>... testClasses) {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(java.util.Arrays.stream(testClasses).map(c -> selectClass(c)).toArray(
                        org.junit.platform.engine.DiscoverySelector[]::new))
                .filters(new HyRtsPostDiscoveryFilter())
                .build();
        Launcher launcher = LauncherFactory.create();
        TestPlan plan = launcher.discover(request);
        Set<String> names = new HashSet<>();
        for (TestIdentifier root : plan.getRoots()) {
            collect(plan, root, names);
        }
        return names;
    }

    private static void collect(TestPlan plan, TestIdentifier id, Set<String> names) {
        id.getSource().ifPresent(source -> {
            if (source instanceof ClassSource) {
                names.add(((ClassSource) source).getClassName());
            } else if (source instanceof MethodSource) {
                names.add(((MethodSource) source).getClassName());
            }
        });
        for (TestIdentifier child : plan.getChildren(id)) {
            collect(plan, child, names);
        }
    }
}
