import java.util.Arrays;

import org.junit.platform.engine.DiscoverySelector;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

/**
 * Runs the given test classes in this JVM and prints one line per failure:
 * "FAIL <class>#<method>" or "FAIL <class>#<class-level>". With -Dfailfast=true it
 * exits with code 3 on the first failure. Exit code 0 = all passed, 1 = failures.
 */
public class FastRunner {
    public static void main(String[] args) {
        boolean failFast = Boolean.getBoolean("failfast");
        boolean[] failed = {false};
        DiscoverySelector[] sel = Arrays.stream(args).map(DiscoverySelectors::selectClass)
                .toArray(DiscoverySelector[]::new);
        Launcher launcher = LauncherFactory.create();
        launcher.execute(LauncherDiscoveryRequestBuilder.request().selectors(sel).build(),
                new TestExecutionListener() {
                    @Override
                    public void executionFinished(TestIdentifier id, TestExecutionResult r) {
                        if (r.getStatus() == TestExecutionResult.Status.SUCCESSFUL) return;
                        Object s = id.getSource().orElse(null);
                        String name;
                        if (s instanceof MethodSource) {
                            MethodSource m = (MethodSource) s;
                            name = m.getClassName() + "#" + m.getMethodName();
                        } else if (s instanceof ClassSource) {
                            name = ((ClassSource) s).getClassName() + "#<class-level>";
                        } else {
                            return;
                        }
                        failed[0] = true;
                        System.out.println("FAIL " + name);
                        System.out.flush();
                        if (failFast) Runtime.getRuntime().halt(3);
                    }
                });
        System.out.flush();
        Runtime.getRuntime().halt(failed[0] ? 1 : 0); // halt: tests may leave non-daemon threads
    }
}
