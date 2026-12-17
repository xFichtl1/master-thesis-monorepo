/*
 * Decides which classes get instrumented.
 * Always skips JDK, agent-internal (org.hyrts.next and relocated org.hyrts.next.internal), JUnit,
 * and build-tool classes
 */
package org.hyrts.next.agent.instrument;

import org.hyrts.next.core.config.ClassPatternFilter;
import org.hyrts.next.core.config.HyRtsConfig;

import java.io.File;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ClassFilter {

    /** This tool, including its relocated dependencies. */
    private static final String OWN_PREFIX = "org/hyrts/next/";

    /** The JDK and the test/build runtime, skipped unless the class is the project's own code. */
    private static final String[] JDK_PREFIXES = {"java/", "javax/", "jdk/", "sun/", "com/sun/"};
    private static final String[] FRAMEWORK_PREFIXES = {
            "junit/", "org/junit/", "org/hamcrest/", "org/apache/maven/", "org/gradle/",
    };

    /** {@code null} when no config is available (degrades to prefix-only, no user patterns). */
    private final ClassPatternFilter patternFilter;

    /** When false, classes loaded from a jar (libraries) are not instrumented. */
    private final boolean traceLib;

    /** Normalized absolute paths that carry the project's own code */
    private final List<String> projectRoots;

    /** No config */
    public ClassFilter() {
        this.patternFilter = null;
        this.traceLib = true;
        this.projectRoots = Collections.emptyList();
    }

    public ClassFilter(HyRtsConfig config) {
        this.patternFilter = config == null ? null : ClassPatternFilter.from(config);
        // No config = permissive: instrument everything that clears the prefix/pattern filters,
        // including library jars (the diff side is likewise unfiltered without a config).
        this.traceLib = config == null || config.traceLib();
        this.projectRoots = config == null
                ? Collections.emptyList()
                : normalizeRoots(config.projectRoots());
    }

    public boolean shouldInstrument(String internalClassName) {
        return isEligible(internalClassName) && !startsWithAny(internalClassName, JDK_PREFIXES);
    }

    public boolean shouldInstrument(String internalClassName, ProtectionDomain protectionDomain) {
        if (!isEligible(internalClassName)) {
            return false;
        }
        if (isProjectCode(protectionDomain)) {
            return true;
        }
        return !startsWithAny(internalClassName, JDK_PREFIXES)
                && !startsWithAny(internalClassName, FRAMEWORK_PREFIXES)
                && (traceLib || !isFromJar(protectionDomain));
    }

    /** Not generated, not this tool, and inside the user's include/exclude patterns. */
    private boolean isEligible(String internalClassName) {
        return internalClassName != null
                && !internalClassName.contains("$$Lambda")
                && !internalClassName.contains("/$Proxy")
                && !internalClassName.startsWith(OWN_PREFIX)
                && (patternFilter == null || patternFilter.isIncluded(internalClassName));
    }

    private static boolean startsWithAny(String internalClassName, String[] prefixes) {
        for (String prefix : prefixes) {
            if (internalClassName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** Loaded from a file-system directory (build output) or from a declared project-root jar. */
    private boolean isProjectCode(ProtectionDomain protectionDomain) {
        String path = codeSourcePath(protectionDomain);
        return path != null && (!isFromJar(protectionDomain) || isProjectRoot(path));
    }

    private boolean isProjectRoot(String path) {
        for (String root : projectRoots) {
            if (path.equals(root) || path.startsWith(root + File.separator)) {
                return true;
            }
        }
        return false;
    }

    /** The class origin as a normalized absolute filesystem path, or {@code null} if not a file. */
    private static String codeSourcePath(ProtectionDomain protectionDomain) {
        if (protectionDomain == null) {
            return null;
        }
        CodeSource codeSource = protectionDomain.getCodeSource();
        if (codeSource == null || codeSource.getLocation() == null) {
            return null;
        }
        URL location = codeSource.getLocation();
        if (!"file".equalsIgnoreCase(location.getProtocol())) {
            return null;
        }
        try {
            return Paths.get(location.toURI()).toAbsolutePath().normalize().toString();
        } catch (URISyntaxException | RuntimeException e) {
            return null;
        }
    }

    private static List<String> normalizeRoots(List<String> roots) {
        List<String> normalized = new ArrayList<>();
        for (String root : roots) {
            if (root == null || root.isEmpty()) {
                continue;
            }
            try {
                normalized.add(Paths.get(root).toAbsolutePath().normalize().toString());
            } catch (RuntimeException e) {
                // An unparseable root simply never matches. Fail toward the traceLib default.
            }
        }
        return normalized;
    }

    private static boolean isFromJar(ProtectionDomain protectionDomain) {
        if (protectionDomain == null) {
            return true;
        }
        CodeSource codeSource = protectionDomain.getCodeSource();
        if (codeSource == null || codeSource.getLocation() == null) {
            return true;
        }
        URL location = codeSource.getLocation();
        // jar and jrt: for the JDK's own modules
        if (!"file".equalsIgnoreCase(location.getProtocol())) {
            return true;
        }
        String path = location.getPath();
        return path != null && path.toLowerCase().endsWith(".jar");
    }
}
