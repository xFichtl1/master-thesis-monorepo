package org.hyrts.next.agent.instrument;

import org.hyrts.next.core.config.HyRtsConfig;
import org.junit.jupiter.api.Test;

import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ClassFilterTest {

    private final ClassFilter filter = new ClassFilter();

    @Test
    public void accessSitesSkipTheJdkAndTheAgentButNotFrameworkPackages() {
        assertFalse(filter.shouldInstrument("java/lang/String"));
        assertFalse(filter.shouldInstrument("org/hyrts/next/agent/rt/Tracer"));
        assertFalse(filter.shouldInstrument("org/hyrts/next/internal/asm/ClassReader"));
        assertFalse(filter.shouldInstrument(null));
        // No origin is known at an access site: a project may live under a framework package.
        assertTrue(filter.shouldInstrument("org/apache/maven/plugins/foo/Constants"));
    }

    /**
     * Build output is the project's own code whatever its package: a Maven plugin lives under
     * org/apache/maven/, JNA under com/sun/. ClasspathScanner diffs those classes, so the agent must
     * record them too. Only this tool's own package stays out.
     */
    @Test
    public void projectCodeIsInstrumentedWhateverItsPackage() throws MalformedURLException {
        ClassFilter configured = new ClassFilter(HyRtsConfig.builder()
                .stateDirectory(Paths.get("target"))
                .traceLib(true)
                .projectRoots(Collections.singletonList("/repo/core/target/core.jar"))
                .build());
        ProtectionDomain buildOutput = domainAt("file:/repo/plugin/target/classes/");

        assertTrue(configured.shouldInstrument("org/apache/maven/plugins/foo/FooMojo", buildOutput));
        assertTrue(configured.shouldInstrument("com/sun/jna/Native", buildOutput));
        assertTrue(configured.shouldInstrument("org/apache/maven/plugins/core/Shared",
                domainAt("file:/repo/core/target/core.jar")));
        assertFalse(configured.shouldInstrument("org/hyrts/next/agent/rt/Tracer", buildOutput));
        // The same package from a library jar is the build tool, not the project.
        assertFalse(configured.shouldInstrument("org/apache/maven/project/MavenProject",
                domainAt("file:/home/user/.m2/repository/org/apache/maven/maven-core/3.9.9/maven-core-3.9.9.jar")));
    }

    @Test
    public void excludesSyntheticLambdaAndProxyClasses() {
        assertFalse(filter.shouldInstrument("org/example/Foo$$Lambda$12/0x0000000801234567"));
        assertFalse(filter.shouldInstrument("com/example/$Proxy7"));
    }

    @Test
    public void includesOrdinaryProjectClasses() {
        assertTrue(filter.shouldInstrument("org/example/Foo"));
    }

    @Test
    public void includesTheItestFixturesOwnPackage() {
        // The itest fixtures deliberately live under com.example.itest, entirely outside
        // org.hyrts.next, precisely so they never collide with the bare prefix below
        assertTrue(filter.shouldInstrument("com/example/itest/T3"));
        assertTrue(filter.shouldInstrument("com/example/itest/T3Test"));
    }

    @Test
    public void excludesAnySubpackageOfTheToolsOwnRootPackage() {
        assertFalse(filter.shouldInstrument("org/hyrts/next/whatever/Anything"));
    }

    @Test
    public void appliesConfigIncludeExcludePatternsOnTopOfPrefixes() {
        HyRtsConfig config = HyRtsConfig.builder()
                .stateDirectory(Paths.get("target"))
                .includePatterns(Collections.singletonList("com/example/**"))
                .excludePatterns(Collections.singletonList("com/example/generated/**"))
                .build();
        ClassFilter configured = new ClassFilter(config);

        assertTrue(configured.shouldInstrument("com/example/Foo"));
        assertFalse(configured.shouldInstrument("com/example/generated/Gen"));
        // Outside the include patterns -> filtered out even though no prefix excludes it
        assertFalse(configured.shouldInstrument("org/other/Baz"));
        // Hardcoded prefixes still win regardless of includes
        assertFalse(configured.shouldInstrument("java/lang/String"));
    }

    @Test
    public void nullConfigBehavesLikeThePrefixOnlyFilter() {
        ClassFilter configured = new ClassFilter((HyRtsConfig) null);
        assertTrue(configured.shouldInstrument("com/example/Foo"));
        assertFalse(configured.shouldInstrument("java/lang/String"));
    }

    @Test
    public void traceLibFalseExcludesJarLoadedClassesButKeepsDirectoryOnes()
            throws MalformedURLException {
        ClassFilter configured = new ClassFilter(config(false));

        // Library class loaded from a jar: excluded
        assertFalse(configured.shouldInstrument("com/example/Foo",
                domainAt("file:/home/user/.m2/repository/some/lib/1.0/lib-1.0.jar")));
        // Project class loaded from a build-output directory: instrumented
        assertTrue(configured.shouldInstrument("com/example/Foo",
                domainAt("file:/home/user/project/target/classes/")));
    }

    @Test
    public void traceLibTrueInstrumentsJarLoadedClasses() throws MalformedURLException {
        ClassFilter configured = new ClassFilter(config(true));
        assertTrue(configured.shouldInstrument("com/example/Foo",
                domainAt("file:/home/user/.m2/repository/some/lib/1.0/lib-1.0.jar")));
    }

    @Test
    public void traceLibFalseTreatsUnknownOriginAsLibrary() {
        ClassFilter configured = new ClassFilter(config(false));
        // null ProtectionDomain / null CodeSource -> excluded when not tracing libraries
        assertFalse(configured.shouldInstrument("com/example/Foo", (ProtectionDomain) null));
        assertFalse(configured.shouldInstrument("com/example/Foo",
                new ProtectionDomain(null, null)));
    }

    @Test
    public void traceLibFalseTreatsJdkModulesAsLibrary() throws MalformedURLException {
        // A platform-loader JDK class outside the java/javax prefixes (java.security.jgss): its
        // loader cannot see Tracer, so instrumenting it breaks the class
        ClassFilter configured = new ClassFilter(config(false));
        assertFalse(configured.shouldInstrument("org/ietf/jgss/Oid", domainAt("jrt:/java.security.jgss")));
    }

    @Test
    public void traceLibNeverOverridesTheHardcodedPrefixExclusions() throws MalformedURLException {
        ClassFilter configured = new ClassFilter(config(true));

        assertFalse(configured.shouldInstrument("org/junit/Test",
                domainAt("file:/home/user/.m2/repository/junit/junit/4.13.2/junit-4.13.2.jar")));
    }

    @Test
    public void projectRootJarIsInstrumentedDespiteTraceLibFalse() throws MalformedURLException {
        HyRtsConfig config = HyRtsConfig.builder()
                .stateDirectory(Paths.get("target"))
                .traceLib(false)
                .projectRoots(Collections.singletonList("/repo/lib/build/libs/lib.jar"))
                .build();
        ClassFilter configured = new ClassFilter(config);

        assertTrue(configured.shouldInstrument("com/example/lib/Lib",
                domainAt("file:/repo/lib/build/libs/lib.jar")));
        // A third-party jar (not a project root) stays excluded
        assertFalse(configured.shouldInstrument("com/example/other/Other",
                domainAt("file:/home/user/.m2/repository/some/lib/1.0/lib-1.0.jar")));
    }

    private static HyRtsConfig config(boolean traceLib) {
        return HyRtsConfig.builder().stateDirectory(Paths.get("target")).traceLib(traceLib).build();
    }

    private static ProtectionDomain domainAt(String url) throws MalformedURLException {
        return new ProtectionDomain(
                new CodeSource(new URL(url), (Certificate[]) null), null);
    }
}
