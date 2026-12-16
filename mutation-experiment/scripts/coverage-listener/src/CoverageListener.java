import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.TreeSet;

import org.jacoco.agent.rt.RT;
import org.jacoco.core.data.ExecutionDataReader;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;

/**
 * Per-test-class coverage: resets the JaCoCo agent when a top-level test class starts and,
 * when it finishes, writes the names of all classes with at least one hit probe to
 * ${covmap.dir}/<TestClass>.txt. Only correct if test classes run sequentially per JVM.
 */
public class CoverageListener implements TestExecutionListener {
    private TestPlan plan;

    @Override
    public void testPlanExecutionStarted(TestPlan testPlan) {
        plan = testPlan;
    }

    private static boolean isTopLevelClass(TestPlan plan, TestIdentifier id) {
        if (!(id.getSource().orElse(null) instanceof ClassSource)) return false;
        return id.getParentIdObject().map(plan::getTestIdentifier)
                .map(p -> !(p.getSource().orElse(null) instanceof ClassSource)).orElse(true);
    }

    @Override
    public void executionStarted(TestIdentifier id) {
        if (plan != null && isTopLevelClass(plan, id)) RT.getAgent().reset();
    }

    @Override
    public void executionFinished(TestIdentifier id, TestExecutionResult result) {
        if (plan == null || !isTopLevelClass(plan, id)) return;
        String testClass = ((ClassSource) id.getSource().get()).getClassName();
        TreeSet<String> covered = new TreeSet<>();
        try {
            byte[] exec = RT.getAgent().getExecutionData(true);
            ExecutionDataReader reader = new ExecutionDataReader(new ByteArrayInputStream(exec));
            reader.setSessionInfoVisitor(info -> { });
            reader.setExecutionDataVisitor(d -> {
                if (d.hasHits()) covered.add(d.getName().replace('/', '.'));
            });
            reader.read();
            Path dir = Paths.get(System.getProperty("covmap.dir", "covmap"));
            Files.createDirectories(dir);
            Files.write(dir.resolve(testClass + ".txt"),
                    String.join("\n", covered).getBytes(StandardCharsets.UTF_8));
            Files.write(dir.resolve(testClass + ".exec"), exec); // raw data, for line coverage
        } catch (IOException e) {
            throw new RuntimeException("coverage dump failed for " + testClass, e);
        }
    }
}
