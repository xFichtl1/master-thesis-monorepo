/*
 * JUnit Platform TestExecutionListener translating class-container start/finish events
 * into TestLifecycleBridge.testClassStarted/Finished calls.
 */
package org.hyrts.next.junit5;

import org.hyrts.next.agent.rt.TestClassWindows;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

import java.lang.annotation.Annotation;
import java.util.Optional;

public class HyRtsExecutionListener implements TestExecutionListener {

    private final TestClassWindows windows = new TestClassWindows();

    private volatile TestPlan testPlan;

    @Override
    public void testPlanExecutionStarted(TestPlan plan) {
        this.testPlan = plan;
    }

    @Override
    public void executionStarted(TestIdentifier identifier) {
        if (!isTopLevelClassContainer(identifier)) {
            return;
        }
        windows.open(identifier.getUniqueId(), classNameOf(identifier));
    }

    /**
     * Any FAILED result inside a class's window marks the whole class red.
     * ABORTED marks it red only for a class container.
     */
    @Override
    public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
        TestExecutionResult.Status status = result.getStatus();
        if (status == TestExecutionResult.Status.FAILED
                || (status == TestExecutionResult.Status.ABORTED && isClassContainer(identifier))) {
            markFailed(identifier);
        }
        windows.close(identifier.getUniqueId());
    }

    @Override
    public void executionSkipped(TestIdentifier identifier, String reason) {
        if (!isClassContainer(identifier)) {
            return;
        }
        boolean forGood = carriesStaticSkip(identifier);
        if (isTopLevelClassContainer(identifier)) {
            windows.openSkipped(classNameOf(identifier), forGood);
        } else if (!forGood) {
            markFailed(identifier);
        }
    }

    /** Class-level @Disabled (Jupiter) or @Ignore (JUnit 4 via vintage), looked up by name. */
    private static boolean carriesStaticSkip(TestIdentifier identifier) {
        try {
            Class<?> testClass = ((ClassSource) identifier.getSource().get()).getJavaClass();
            for (Annotation annotation : testClass.getAnnotations()) {
                String name = annotation.annotationType().getName();
                if (name.equals("org.junit.jupiter.api.Disabled") || name.equals("org.junit.Ignore")) {
                    return true;
                }
            }
        } catch (RuntimeException | LinkageError e) {
            // treat it as a runtime skip, which keeps the class selected.
        }
        return false;
    }

    @Override
    public void testPlanExecutionFinished(TestPlan plan) {
        windows.closeAll();
        this.testPlan = null;
    }

    private void markFailed(TestIdentifier identifier) {
        TestPlan plan = this.testPlan;
        for (TestIdentifier current = identifier; current != null; ) {
            if (windows.markFailed(current.getUniqueId())) {
                return;
            }
            current = plan == null ? null : plan.getParent(current).orElse(null);
        }
    }

    /**
     * A class container with no other ClassSource above it in the plan
     */
    private boolean isTopLevelClassContainer(TestIdentifier identifier) {
        if (!isClassContainer(identifier)) {
            return false;
        }
        TestPlan plan = this.testPlan;
        if (plan == null) {
            return true;
        }
        for (Optional<TestIdentifier> parent = plan.getParent(identifier);
             parent.isPresent();
             parent = plan.getParent(parent.get())) {
            if (classNameOf(parent.get()) != null) {
                return false;
            }
        }
        return true;
    }

    private static boolean isClassContainer(TestIdentifier identifier) {
        return identifier.isContainer() && classNameOf(identifier) != null;
    }

    /** The identifier's test class, or null when it is not class-sourced (engine, method, dynamic). */
    private static String classNameOf(TestIdentifier identifier) {
        TestSource source = identifier.getSource().orElse(null);
        return source instanceof ClassSource ? ((ClassSource) source).getClassName() : null;
    }
}
