/*
 * Framework-agnostic bookkeeping for open test-class "windows", shared by the hyrts-junit4 and
 * hyrts-junit5 listeners. A window is the interval between a test class's boundary-start and
 * boundary-finish events, during which the collector attributes probes to that class. This class
 * owns the concurrency-sensitive parts that are IDENTICAL across the two frameworks.
 */
package org.hyrts.next.agent.rt;

import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class TestClassWindows {

    /** Class names with a window open anywhere in THIS JVM, across all listener instances. */
    private static final Set<String> OPEN_CLASSES = ConcurrentHashMap.newKeySet();

    /** Open windows this listener instance owns, keyed by the caller's node id. */
    private final ConcurrentMap<String, Window> windows = new ConcurrentHashMap<>();

    /**
     * Opens a window for {@code className}, keyed by {@code nodeId}, and fires testClassStarted -
     * unless the class already has an open window somewhere in this JVM, in which case this is a
     * no-op returning false.
     */
    public boolean open(String nodeId, String className) {
        if (!OPEN_CLASSES.add(className)) {
            return false;
        }
        windows.put(nodeId, new Window(className));
        TestLifecycleBridge.testClassStarted(className);
        return true;
    }

    /**
     * Marks the window {@code nodeId} red, if this instance owns it. Returns whether it did, so a
     * caller walking an ancestor chain (JUnit 5) can stop at the innermost enclosing window.
     */
    public boolean markFailed(String nodeId) {
        Window window = windows.get(nodeId);
        if (window != null) {
            window.failed = true;
            return true;
        }
        return false;
    }

    /** Closes the window {@code nodeId} if open, firing testClassFinished with its pass/fail verdict. */
    public void close(String nodeId) {
        Window window = windows.remove(nodeId);
        if (window != null) {
            closeWindow(window);
        }
    }

    /** Opens and immediately closes a window for a class that was SKIPPED */
    public void openSkipped(String className, boolean forGood) {
        if (!OPEN_CLASSES.add(className)) {
            return;
        }
        TestLifecycleBridge.testClassStarted(className);
        Window window = new Window(className);
        window.failed = !forGood;
        closeWindow(window);
    }

    /**
     * Closes every window still open - a class whose finish event never arrived (an engine-level
     * abort).
     */
    public void closeAll() {
        for (Iterator<Window> it = windows.values().iterator(); it.hasNext(); ) {
            Window window = it.next();
            it.remove();
            closeWindow(window);
        }
    }

    private void closeWindow(Window window) {
        OPEN_CLASSES.remove(window.className);
        TestLifecycleBridge.testClassFinished(window.className, !window.failed);
    }

    /** One open test class: the name its coverage is keyed by, plus whether anything in it went red. */
    private static final class Window {
        private final String className;
        private volatile boolean failed;

        private Window(String className) {
            this.className = className;
        }
    }
}
