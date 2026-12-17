package org.hyrts.next.core.config;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClassPatternFilterTest {

    @Test
    void emptyPatternsIncludeEverything() {
        ClassPatternFilter filter = new ClassPatternFilter(
                Collections.emptyList(), Collections.emptyList());
        assertTrue(filter.isIncluded("com/example/Foo"));
        assertTrue(filter.isIncluded("anything/at/All"));
    }

    @Test
    void nonEmptyIncludeRestrictsToMatches() {
        ClassPatternFilter filter = new ClassPatternFilter(
                Collections.singletonList("com/example/**"), Collections.emptyList());
        assertTrue(filter.isIncluded("com/example/Foo"));
        assertTrue(filter.isIncluded("com/example/sub/Bar"));
        assertFalse(filter.isIncluded("org/other/Baz"));
    }

    @Test
    void excludeWinsOverInclude() {
        ClassPatternFilter filter = new ClassPatternFilter(
                Collections.singletonList("com/example/**"),
                Collections.singletonList("com/example/generated/**"));
        assertTrue(filter.isIncluded("com/example/Foo"));
        assertFalse(filter.isIncluded("com/example/generated/Gen"));
    }

    @Test
    void singleStarStaysWithinASegment() {
        ClassPatternFilter filter = new ClassPatternFilter(
                Collections.singletonList("com/example/*"), Collections.emptyList());
        assertTrue(filter.isIncluded("com/example/Foo"));
        assertFalse(filter.isIncluded("com/example/sub/Bar"));
    }

    @Test
    void doubleStarCrossesSegments() {
        ClassPatternFilter filter = new ClassPatternFilter(
                Collections.singletonList("**/Foo"), Collections.emptyList());
        assertTrue(filter.isIncluded("com/example/Foo"));
        assertTrue(filter.isIncluded("Foo"));
        assertFalse(filter.isIncluded("com/example/FooBar"));
    }

    @Test
    void dotIsAcceptedAsPackageSeparatorInPatterns() {
        ClassPatternFilter filter = new ClassPatternFilter(
                Collections.singletonList("com.example.**"), Collections.emptyList());
        assertTrue(filter.isIncluded("com/example/Foo"));
        assertFalse(filter.isIncluded("com/other/Foo"));
    }

    @Test
    void matchesAgainstDottedNamesToo() {
        // Callers holding a dotted name (ClasspathScanner.className()) must still be filtered.
        ClassPatternFilter filter = new ClassPatternFilter(
                Collections.emptyList(), Collections.singletonList("com/example/**"));
        assertFalse(filter.isIncluded("com.example.Foo"));
        assertTrue(filter.isIncluded("com.other.Foo"));
    }

    @Test
    void questionMarkMatchesOneNonSlashCharacter() {
        ClassPatternFilter filter = new ClassPatternFilter(
                Collections.singletonList("com/example/T?"), Collections.emptyList());
        assertTrue(filter.isIncluded("com/example/T1"));
        assertFalse(filter.isIncluded("com/example/T12"));
    }

    @Test
    void innerClassDollarIsMatchedLiterally() {
        ClassPatternFilter filter = new ClassPatternFilter(
                Collections.emptyList(), Collections.singletonList("com/example/Foo$*"));
        assertFalse(filter.isIncluded("com/example/Foo$Inner"));
        assertTrue(filter.isIncluded("com/example/FooX"));
    }

    @Test
    void blankPatternsAreIgnored() {
        ClassPatternFilter filter = new ClassPatternFilter(
                Arrays.asList("", "  "), Collections.emptyList());
        assertTrue(filter.isIncluded("com/example/Foo"));
    }
}
