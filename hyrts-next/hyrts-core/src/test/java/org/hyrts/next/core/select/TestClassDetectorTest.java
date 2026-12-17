package org.hyrts.next.core.select;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestClassDetectorTest {

    @Test
    void detectsJUnit4TestMethodAnnotation(@TempDir Path dir) throws IOException {
        writeClass(dir, "FooTest", classWithMethodAnnotation("FooTest", "Lorg/junit/Test;"));

        Set<String> detected = new TestClassDetector().detect(dir);

        assertEquals(Collections.singleton("FooTest"), detected);
    }

    @Test
    void detectsJUnit5TestMethodAnnotation(@TempDir Path dir) throws IOException {
        writeClass(dir, "BarTest", classWithMethodAnnotation("BarTest", "Lorg/junit/jupiter/api/Test;"));

        Set<String> detected = new TestClassDetector().detect(dir);

        assertEquals(Collections.singleton("BarTest"), detected);
    }

    @Test
    void detectsJUnit4RunWithClassAnnotationForCustomRunners(@TempDir Path dir) throws IOException {
        writeClass(dir, "SuiteTest", classWithClassAnnotation("SuiteTest", "Lorg/junit/runner/RunWith;"));

        Set<String> detected = new TestClassDetector().detect(dir);

        assertEquals(Collections.singleton("SuiteTest"), detected);
    }

    @Test
    void plainClassWithNoAnnotationsIsNotATest(@TempDir Path dir) throws IOException {
        writeClass(dir, "PlainPojo", classWithMethodAnnotation("PlainPojo", null));

        Set<String> detected = new TestClassDetector().detect(dir);

        assertTrue(detected.isEmpty());
    }

    @Test
    void scansMultipleRootsAndSkipsMissingOnes(@TempDir Path base) throws IOException {
        Path productionClasses = base.resolve("classes");
        Path testClasses = base.resolve("test-classes");
        Path nonExistent = base.resolve("does-not-exist");
        Files.createDirectories(productionClasses);
        writeClass(productionClasses, "Foo", classWithMethodAnnotation("Foo", null));
        writeClass(testClasses, "FooTest", classWithMethodAnnotation("FooTest", "Lorg/junit/jupiter/api/Test;"));

        Set<String> detected = new TestClassDetector().detect(productionClasses, testClasses, nonExistent);

        assertEquals(Collections.singleton("FooTest"), detected);
        assertFalse(detected.contains("Foo"));
    }

    @Test
    void detectsSubclassThatOnlyInheritsTestMethods(@TempDir Path dir) throws IOException {
        writeClass(dir, "AbstractBaseTest", classWithMethodAnnotation("AbstractBaseTest",
                "Lorg/junit/Test;", Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "java/lang/Object"));
        writeClass(dir, "ConcreteTest", classWithMethodAnnotation("ConcreteTest",
                null, Opcodes.ACC_PUBLIC, "AbstractBaseTest"));

        Set<String> detected = new TestClassDetector().detect(dir);

        assertEquals(Collections.singleton("ConcreteTest"), detected);
    }

    @Test
    void abstractClassDeclaringTestMethodsIsNotItselfATest(@TempDir Path dir) throws IOException {
        writeClass(dir, "AbstractBaseTest", classWithMethodAnnotation("AbstractBaseTest",
                "Lorg/junit/Test;", Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "java/lang/Object"));

        assertTrue(new TestClassDetector().detect(dir).isEmpty());
    }

    @Test
    void detectsSubclassOfABaseInASupertypeRoot(@TempDir Path base) throws IOException {
        Path own = base.resolve("own");
        Path upstream = base.resolve("upstream");
        writeClass(upstream, "AbstractBaseTest", classWithMethodAnnotation("AbstractBaseTest",
                "Lorg/junit/Test;", Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "java/lang/Object"));
        writeClass(upstream, "UpstreamTest", classWithMethodAnnotation("UpstreamTest", "Lorg/junit/Test;"));
        writeClass(own, "ConcreteTest", classWithMethodAnnotation("ConcreteTest",
                null, Opcodes.ACC_PUBLIC, "AbstractBaseTest"));

        assertTrue(new TestClassDetector().detect(own).isEmpty());
        assertEquals(Collections.singleton("ConcreteTest"), new TestClassDetector().detect(
                Collections.singletonList(own), Collections.singletonList(upstream)));
    }

    @Test
    void subclassOfAnUnscannedSupertypeIsNotATest(@TempDir Path dir) throws IOException {
        writeClass(dir, "OrphanTest", classWithMethodAnnotation("OrphanTest",
                null, Opcodes.ACC_PUBLIC, "com/somewhere/else/NotScannedBase"));

        assertTrue(new TestClassDetector().detect(dir).isEmpty());
    }

    @Test
    void detectsConcreteClassImplementingTestInterfaceWithDefaultMethods(@TempDir Path dir) throws IOException {
        writeClass(dir, "TestInterface", testInterface("TestInterface",
                "Lorg/junit/jupiter/api/Test;", (String[]) null));
        writeClass(dir, "ImplTest", classImplementing("ImplTest", "java/lang/Object", "TestInterface"));

        Set<String> detected = new TestClassDetector().detect(dir);

        assertEquals(Collections.singleton("ImplTest"), detected);
    }

    @Test
    void detectsAcrossExtendedTestInterfaces(@TempDir Path dir) throws IOException {
        writeClass(dir, "BaseTestApi", testInterface("BaseTestApi",
                "Lorg/junit/jupiter/api/Test;", (String[]) null));
        writeClass(dir, "MidTestApi", testInterface("MidTestApi", null, new String[]{"BaseTestApi"}));
        writeClass(dir, "ImplTest", classImplementing("ImplTest", "java/lang/Object", "MidTestApi"));

        assertEquals(Collections.singleton("ImplTest"), new TestClassDetector().detect(dir));
    }

    @Test
    void nestedClassDeclaringTestMethodsIsNotItselfATest(@TempDir Path dir) throws IOException {
        writeClass(dir, "OuterTest", memberClass("OuterTest", null, "Lorg/junit/jupiter/api/Test;"));
        writeClass(dir, "OuterTest$Inner", memberClass("OuterTest$Inner", "OuterTest",
                "Lorg/junit/jupiter/api/Test;"));

        Set<String> detected = new TestClassDetector().detect(dir);

        assertEquals(Collections.singleton("OuterTest"), detected);
    }

    @Test
    void nestedClassWithOnlyAClassLevelAnnotationIsNotATestEither(@TempDir Path dir) throws IOException {
        writeClass(dir, "EnclosedTest", memberClass("EnclosedTest", null, null,
                "Lorg/junit/runner/RunWith;"));
        writeClass(dir, "EnclosedTest$Inner", memberClass("EnclosedTest$Inner", "EnclosedTest", null,
                "Lorg/junit/runner/RunWith;"));

        Set<String> detected = new TestClassDetector().detect(dir);

        assertEquals(Collections.singleton("EnclosedTest"), detected);
    }

    private static byte[] memberClass(String className, String outerName, String methodAnnotationDescriptor) {
        return memberClass(className, outerName, methodAnnotationDescriptor, null);
    }

    /**
     * A class carrying an InnerClasses entry for ITSELF - which is what the compiler emits for a
     * nested class, and what distinguishes it from a top-level one. {@code outerName} null means
     * "this class is the enclosing one", i.e. it merely mentions its members.
     */
    private static byte[] memberClass(String className, String outerName,
                                      String methodAnnotationDescriptor, String classAnnotationDescriptor) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, className, null, "java/lang/Object", null);
        if (classAnnotationDescriptor != null) {
            cw.visitAnnotation(classAnnotationDescriptor, true).visitEnd();
        }
        String innerName = outerName == null ? className + "$Inner" : className;
        cw.visitInnerClass(innerName, outerName == null ? className : outerName, "Inner",
                Opcodes.ACC_PUBLIC);
        writeDefaultConstructor(cw, "java/lang/Object");
        if (methodAnnotationDescriptor != null) {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "testSomething", "()V", null, null);
            mv.visitAnnotation(methodAnnotationDescriptor, true).visitEnd();
            mv.visitCode();
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    /**
     * An interface optionally declaring a @Test default method and optionally extending other
     * interfaces. {@code methodAnnotationDescriptor} null means a plain (extending) interface with no
     * test method of its own.
     */
    private static byte[] testInterface(String name, String methodAnnotationDescriptor,
                                        String[] superInterfaces) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE,
                name, null, "java/lang/Object", superInterfaces);
        if (methodAnnotationDescriptor != null) {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "testSomething", "()V", null, null);
            mv.visitAnnotation(methodAnnotationDescriptor, true).visitEnd();
            mv.visitCode();
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] classImplementing(String name, String superName, String... interfaces) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, name, null, superName, interfaces);
        writeDefaultConstructor(cw, superName);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void writeClass(Path dir, String className, byte[] bytes) throws IOException {
        Files.createDirectories(dir);
        Files.write(dir.resolve(className + ".class"), bytes);
    }

    private static byte[] classWithMethodAnnotation(String className, String methodAnnotationDescriptor) {
        return classWithMethodAnnotation(className, methodAnnotationDescriptor,
                Opcodes.ACC_PUBLIC, "java/lang/Object");
    }

    private static byte[] classWithMethodAnnotation(String className, String methodAnnotationDescriptor,
                                                    int access, String superName) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, access, className, null, superName, null);
        writeDefaultConstructor(cw, superName);

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "testSomething", "()V", null, null);
        if (methodAnnotationDescriptor != null) {
            mv.visitAnnotation(methodAnnotationDescriptor, true).visitEnd();
        }
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] classWithClassAnnotation(String className, String classAnnotationDescriptor) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, className, null, "java/lang/Object", null);
        cw.visitAnnotation(classAnnotationDescriptor, true).visitEnd();
        writeDefaultConstructor(cw, "java/lang/Object");
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void writeDefaultConstructor(ClassWriter cw, String superName) {
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();
    }
}
