/*
 * Bidirectional mapping between HyRtsConfig and the compact '-javaagent:agent.jar=k1=v1,k2=v2'
 * argument string handed to the test JVM.
 */
package org.hyrts.next.core.config;

import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.util.HyRtsException;
import org.hyrts.next.core.util.HyRtsException.Category;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AgentArgs {

    private static final String RTS = "rts";
    private static final String COVERAGE_LEVEL = "covLevel";
    private static final String EXECUTION_MODE = "execMode";
    private static final String HYBRID_LEVEL = "hybridLevel";
    private static final String TRACE_LIB = "traceLib";
    private static final String TRACE_RTINFO = "traceRTInfo";
    private static final String DEBUG = "debug";
    private static final String STATE_DIR = "stateDir";
    private static final String INCLUDE = "include";
    private static final String EXCLUDE = "exclude";
    private static final String PROJECT_ROOTS = "projectRoots";

    /** Sentinel value for {@link #RTS} when {@link HyRtsConfig#rtsVariant()} is {@code null}. */
    private static final String RTS_NONE = "NONE";

    private static final String PATTERN_JOIN = ";";

    private AgentArgs() {
    }

    public static String encode(HyRtsConfig config) {
        Map<String, String> pairs = new LinkedHashMap<>();
        pairs.put(RTS, config.rtsVariant() == null ? RTS_NONE : config.rtsVariant().name());
        pairs.put(COVERAGE_LEVEL, config.coverageLevel().name());
        pairs.put(EXECUTION_MODE, config.executionMode().name());
        pairs.put(HYBRID_LEVEL, encodeHybridLevel(config.hybridLevel()));
        pairs.put(TRACE_LIB, Boolean.toString(config.traceLib()));
        pairs.put(TRACE_RTINFO, Boolean.toString(config.traceRTInfo()));
        pairs.put(DEBUG, Boolean.toString(config.debug()));
        pairs.put(STATE_DIR, config.stateDirectory().toString());
        pairs.put(INCLUDE, String.join(PATTERN_JOIN, config.includePatterns()));
        pairs.put(EXCLUDE, String.join(PATTERN_JOIN, config.excludePatterns()));
        pairs.put(PROJECT_ROOTS, String.join(PATTERN_JOIN, config.projectRoots()));

        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, String> entry : pairs.entrySet()) {
            if (result.length() > 0) {
                result.append(',');
            }
            result.append(entry.getKey()).append('=').append(escape(entry.getValue()));
        }
        return result.toString();
    }

    public static HyRtsConfig decode(String agentArgs) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String rawPair : splitTopLevel(agentArgs, ',')) {
            if (rawPair.isEmpty()) {
                continue;
            }
            int separator = rawPair.indexOf('=');
            if (separator < 0) {
                throw new HyRtsException(Category.CONFIG, "malformed AgentArgs pair: " + rawPair);
            }
            String key = rawPair.substring(0, separator);
            if (!isKnownKey(key)) {
                throw new HyRtsException(Category.CONFIG, "unknown AgentArgs key: " + key);
            }
            values.put(key, unescape(rawPair.substring(separator + 1)));
        }

        HyRtsConfig.Builder builder = HyRtsConfig.builder();

        String stateDir = require(values, STATE_DIR);
        builder.stateDirectory(Paths.get(stateDir));

        String rts = require(values, RTS);
        if (!RTS_NONE.equals(rts)) {
            builder.rtsVariant(HyRtsConfig.parseEnum(RTS, rts, RtsVariant.class));
        }

        builder.coverageLevel(HyRtsConfig.parseEnum(COVERAGE_LEVEL, require(values, COVERAGE_LEVEL), CoverageLevel.class));
        builder.executionMode(HyRtsConfig.parseEnum(EXECUTION_MODE, require(values, EXECUTION_MODE), ExecutionMode.class));
        builder.hybridLevel(decodeHybridLevel(require(values, HYBRID_LEVEL)));
        builder.traceLib(Boolean.parseBoolean(require(values, TRACE_LIB)));
        builder.traceRTInfo(Boolean.parseBoolean(require(values, TRACE_RTINFO)));
        builder.debug(Boolean.parseBoolean(require(values, DEBUG)));
        builder.includePatterns(splitPatterns(values.get(INCLUDE)));
        builder.excludePatterns(splitPatterns(values.get(EXCLUDE)));
        builder.projectRoots(splitPatterns(values.get(PROJECT_ROOTS)));

        return builder.build();
    }

    private static boolean isKnownKey(String key) {
        switch (key) {
            case RTS:
            case COVERAGE_LEVEL:
            case EXECUTION_MODE:
            case HYBRID_LEVEL:
            case TRACE_LIB:
            case TRACE_RTINFO:
            case DEBUG:
            case STATE_DIR:
            case INCLUDE:
            case EXCLUDE:
            case PROJECT_ROOTS:
                return true;
            default:
                return false;
        }
    }

    private static String require(Map<String, String> values, String key) {
        String value = values.get(key);
        if (value == null) {
            throw new HyRtsException(Category.CONFIG, "missing required AgentArgs key: " + key);
        }
        return value;
    }

    private static List<String> splitPatterns(String joined) {
        if (joined == null || joined.isEmpty()) {
            return new ArrayList<>();
        }
        List<String> patterns = new ArrayList<>();
        for (String pattern : joined.split(PATTERN_JOIN)) {
            patterns.add(pattern);
        }
        return patterns;
    }

    private static String encodeHybridLevel(Set<MethodChangeType> hybridLevel) {
        StringBuilder letters = new StringBuilder();
        for (MethodChangeType type : MethodChangeType.values()) {
            if (type.letter() != '\0' && hybridLevel.contains(type)) {
                letters.append(type.letter());
            }
        }
        return letters.toString();
    }

    private static Set<MethodChangeType> decodeHybridLevel(String letters) {
        Set<MethodChangeType> result = EnumSet.noneOf(MethodChangeType.class);
        for (int i = 0; i < letters.length(); i++) {
            char letter = letters.charAt(i);
            MethodChangeType match = null;
            for (MethodChangeType type : MethodChangeType.values()) {
                if (type.letter() == letter) {
                    match = type;
                    break;
                }
            }
            if (match == null) {
                throw new HyRtsException(Category.CONFIG,
                        "unrecognized hybridLevel letter: " + letter);
            }
            result.add(match);
        }
        return result;
    }

    /** Splits {@code s} on unescaped occurrences of {@code delim}, leaving escapes untouched. */
    private static List<String> splitTopLevel(String s, char delim) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                current.append(c).append(s.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == delim) {
                parts.add(current.toString());
                current.setLength(0);
                i++;
                continue;
            }
            current.append(c);
            i++;
        }
        parts.add(current.toString());
        return parts;
    }

    private static String escape(String value) {
        StringBuilder escaped = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == ',' || c == '=') {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }

    private static String unescape(String value) {
        StringBuilder unescaped = new StringBuilder();
        int i = 0;
        while (i < value.length()) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                unescaped.append(value.charAt(i + 1));
                i += 2;
                continue;
            }
            unescaped.append(c);
            i++;
        }
        return unescaped.toString();
    }
}
