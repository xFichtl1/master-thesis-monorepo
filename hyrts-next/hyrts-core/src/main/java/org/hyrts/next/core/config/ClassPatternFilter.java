/*
 * Decides whether a class name is in scope for HyRTS, given the user's include/exclude patterns
 * from HyRtsConfig.
 */
package org.hyrts.next.core.config;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class ClassPatternFilter {

    private final List<Pattern> includes;
    private final List<Pattern> excludes;

    public ClassPatternFilter(List<String> includePatterns, List<String> excludePatterns) {
        this.includes = compile(includePatterns);
        this.excludes = compile(excludePatterns);
    }

    /** Builds a filter from a config's include/exclude patterns. */
    public static ClassPatternFilter from(HyRtsConfig config) {
        return new ClassPatternFilter(config.includePatterns(), config.excludePatterns());
    }

    /**
     * @param internalClassName the class name in internal slash form, e.g. {@code com/example/Foo}
     * @return whether the class is in scope after applying the include then exclude patterns
     */
    public boolean isIncluded(String internalClassName) {
        String name = internalClassName.replace('.', '/');
        if (!includes.isEmpty() && !matchesAny(includes, name)) {
            return false;
        }
        return !matchesAny(excludes, name);
    }

    private static boolean matchesAny(List<Pattern> patterns, String name) {
        for (Pattern pattern : patterns) {
            if (pattern.matcher(name).matches()) {
                return true;
            }
        }
        return false;
    }

    private static List<Pattern> compile(List<String> globs) {
        List<Pattern> result = new ArrayList<>();
        for (String glob : globs) {
            if (glob != null && !glob.trim().isEmpty()) {
                result.add(Pattern.compile(globToRegex(glob.trim())));
            }
        }
        return result;
    }

    /**
     * Translates one Ant-style glob into a regex over the internal (slash) class name. '.' in the
     * glob is treated as the package separator '/'; '**' matches across '/', '*' matches within a
     * segment, '?' one non-'/' character. All other characters are matched literally.
     */
    private static String globToRegex(String glob) {
        StringBuilder regex = new StringBuilder(glob.length() + 8);
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            switch (c) {
                case '*':
                    if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                        i++; // consume the second '*'
                        char next = i + 1 < glob.length() ? glob.charAt(i + 1) : 0;
                        if (next == '/' || next == '.') {
                            // "**/" matches any run of segments INCLUDING zero, so that e.g.
                            // "**/Foo" matches a root "Foo" as well as "a/b/Foo" (Ant semantics).
                            regex.append("(?:.*/)?");
                            i++; // consume the separator too
                        } else {
                            regex.append(".*");
                        }
                    } else {
                        regex.append("[^/]*");
                    }
                    break;
                case '?':
                    regex.append("[^/]");
                    break;
                case '.':
                case '/':
                    regex.append('/');
                    break;
                // Escape regex metacharacters that can appear in class names/globs.
                case '$':
                case '(':
                case ')':
                case '[':
                case ']':
                case '{':
                case '}':
                case '+':
                case '^':
                case '|':
                case '\\':
                    regex.append('\\').append(c);
                    break;
                default:
                    regex.append(c);
            }
        }
        return regex.toString();
    }
}
