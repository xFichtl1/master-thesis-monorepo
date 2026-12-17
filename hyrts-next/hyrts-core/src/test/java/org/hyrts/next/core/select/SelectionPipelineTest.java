package org.hyrts.next.core.select;

import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.model.TestCoverage;
import org.hyrts.next.core.store.BinaryChecksumStore;
import org.hyrts.next.core.store.FileCoverageStore;
import org.hyrts.next.core.store.StateDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SelectionPipelineTest {

    private static final String SELF = SelectionPipelineTest.class.getName();

    @Test
    void missingBaselineSelectsTestsThatStillHaveCoverage(@TempDir Path tmp) throws IOException {
        Path classes = tmp.resolve("classes");
        Path target = classes.resolve(SELF.replace('.', '/') + ".class");
        Files.createDirectories(target.getParent());
        try (InputStream in = SelectionPipelineTest.class.getResourceAsStream(
                SelectionPipelineTest.class.getSimpleName() + ".class")) {
            Files.copy(in, target);
        }
        Path state = tmp.resolve("state");
        new FileCoverageStore(new StateDirectory(state)).write(
                new TestCoverage(SELF, Collections.singleton(SELF), Collections.emptySet()));

        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(state).build();
        SelectionPipeline.Outcome outcome = SelectionPipeline.run(config,
                Collections.singletonList(classes), Collections.<Path>emptyList(), null);

        assertTrue(outcome.firstRun());
        assertEquals(Collections.singleton(SELF), outcome.selection().selectedTests());
        assertTrue(outcome.selection().excludedTests().isEmpty());
    }

    @Test
    void aTestInheritingFromASupertypeRootFollowsChangesToTheBase(@TempDir Path tmp) throws IOException {
        Path own = tmp.resolve("own");
        Path upstream = tmp.resolve("upstream");
        Path state = tmp.resolve("state");
        writeClass(upstream, "AbstractBaseTest", abstractBaseTest(1));
        writeClass(own, "ConcreteTest", concreteSubclass());
        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(state).build();

        commitBaseline(state, SelectionPipeline.run(config, Collections.singletonList(own),
                Collections.singletonList(upstream), Collections.<Path>emptyList(), null));
        new FileCoverageStore(new StateDirectory(state)).write(new TestCoverage("ConcreteTest",
                new HashSet<>(Arrays.asList("ConcreteTest", "AbstractBaseTest")),
                Collections.singleton(new MethodKey("AbstractBaseTest", "testSomething", "()V"))));

        SelectionPipeline.Outcome unchanged = SelectionPipeline.run(config, Collections.singletonList(own),
                Collections.singletonList(upstream), Collections.<Path>emptyList(), null);
        assertEquals(Collections.singleton("ConcreteTest"), unchanged.selection().excludedTests());

        writeClass(upstream, "AbstractBaseTest", abstractBaseTest(2));
        SelectionPipeline.Outcome changed = SelectionPipeline.run(config, Collections.singletonList(own),
                Collections.singletonList(upstream), Collections.<Path>emptyList(), null);
        assertEquals(Collections.singleton("ConcreteTest"), changed.selection().selectedTests());
    }

    private static void commitBaseline(Path state, SelectionPipeline.Outcome outcome) throws IOException {
        BinaryChecksumStore checksums = new BinaryChecksumStore(new StateDirectory(state));
        checksums.stagePending(outcome.newSnapshot());
        checksums.commitPending();
    }

    private static void writeClass(Path dir, String name, byte[] bytes) throws IOException {
        Files.createDirectories(dir);
        Files.write(dir.resolve(name + ".class"), bytes);
    }

    private static byte[] abstractBaseTest(int variant) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "AbstractBaseTest", null,
                "java/lang/Object", null);
        constructor(cw, "java/lang/Object");
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "testSomething", "()V", null, null);
        mv.visitAnnotation("Lorg/junit/Test;", true).visitEnd();
        mv.visitCode();
        mv.visitIntInsn(Opcodes.BIPUSH, variant);
        mv.visitInsn(Opcodes.POP);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] concreteSubclass() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "ConcreteTest", null, "AbstractBaseTest", null);
        constructor(cw, "AbstractBaseTest");
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void constructor(ClassWriter cw, String superName) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }
}
