/*
 * JUnit 4 RunListener that brackets each test class using JUnit 4.13's boundary events
 * (testSuiteStarted/testSuiteFinished) and forwards them to the agent runtime via the shared
 * TestClassWindows.
 */
package org.hyrts.next.junit4;

import junit.runner.Version;
import org.hyrts.next.agent.rt.TestClassWindows;
import org.junit.runner.Description;
import org.junit.runner.Result;
import org.junit.runner.notification.Failure;
import org.junit.runner.notification.RunListener;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class HyRtsRunListener extends RunListener {

    static final int REQUIRED_MAJOR = 4;
    static final int REQUIRED_MINOR = 13;

    private final TestClassWindows windows = new TestClassWindows();

    private final ConcurrentMap<String, String> nestedIn = new ConcurrentHashMap<>();

    @Override
    public void testRunStarted(Description description) {
        requireSuiteEventSupport(Version.id());
    }

    static void requireSuiteEventSupport(String versionId) {
        int[] mm = parseMajorMinor(versionId);
        if (mm == null) {
            return;
        }
        boolean supported = mm[0] > REQUIRED_MAJOR
                || (mm[0] == REQUIRED_MAJOR && mm[1] >= REQUIRED_MINOR);
        if (!supported) {
            throw new IllegalStateException("[HyRTS] requires JUnit " + REQUIRED_MAJOR + "."
                    + REQUIRED_MINOR + "+, but found JUnit " + versionId + " on the test classpath."
                    + "Upgrade the junit:junit dependency to 4.13.2 or newer");
        }
    }

    private static int[] parseMajorMinor(String versionId) {
        if (versionId == null) {
            return null;
        }
        String[] parts = versionId.split("\\.");
        if (parts.length < 2) {
            return null;
        }
        try {
            return new int[]{Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim())};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public void testSuiteStarted(Description description) {
        String className = classNameOf(description);
        if (className == null || nestedIn.containsKey(className)) {
            return;
        }
        if (windows.open(className, className)) {
            recordNested(description, className);
        }
    }

    @Override
    public void testSuiteFinished(Description description) {
        String className = classNameOf(description);
        if (className == null || nestedIn.containsKey(className)) {
            return;
        }
        windows.close(className);
        nestedIn.values().removeIf(className::equals);
    }

    private void recordNested(Description description, String outer) {
        for (Description child : description.getChildren()) {
            if (child.isSuite()) {
                String childClass = classNameOf(child);
                if (childClass != null && !childClass.equals(outer)) {
                    nestedIn.putIfAbsent(childClass, outer);
                }
                recordNested(child, outer);
            }
        }
    }

    @Override
    public void testIgnored(Description description) {
        if (description.isSuite()) {
            String className = classNameOf(description);
            if (className != null && !nestedIn.containsKey(className)) {
                windows.openSkipped(className, true);
            }
        }
    }

    @Override
    public void testFailure(Failure failure) {
        String className = failure.getDescription().getClassName();
        if (className != null) {
            String outer = nestedIn.get(className);
            windows.markFailed(outer != null ? outer : className);
        }
    }

    @Override
    public void testAssumptionFailure(Failure failure) {
        if (failure.getDescription().isSuite()) {
            testFailure(failure);
        }
    }

    @Override
    public void testRunFinished(Result result) {
        windows.closeAll();
    }

    private static String classNameOf(Description description) {
        return description.getTestClass() != null ? description.getClassName() : null;
    }
}
