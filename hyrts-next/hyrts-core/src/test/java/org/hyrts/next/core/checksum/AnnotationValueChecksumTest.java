package org.hyrts.next.core.checksum;

import org.hyrts.next.core.model.MethodKey;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class AnnotationValueChecksumTest {

    private static final SmartChecksum CHECKSUM = new SmartChecksum();

    @Test
    void classLevelAnnotationValueChangeChangesHeaderAndWholeFile() {
        SmartChecksum.Result v1 = CHECKSUM.compute(annotatedClass(1, 1));
        SmartChecksum.Result v2 = CHECKSUM.compute(annotatedClass(2, 1));

        assertNotEquals(v1.headerChecksumHex(), v2.headerChecksumHex(),
                "class-level annotation parameter change must alter the header checksum");
        assertNotEquals(v1.wholeFileChecksumHex(), v2.wholeFileChecksumHex(),
                "class-level annotation parameter change must alter the whole-file checksum");
    }

    @Test
    void methodLevelAnnotationValueChangeChangesThatMethodChecksum() {
        SmartChecksum.Result v1 = CHECKSUM.compute(annotatedClass(1, 1));
        SmartChecksum.Result v2 = CHECKSUM.compute(annotatedClass(1, 2));

        MethodKey key = new MethodKey("Foo", "run", "()V");
        assertNotEquals(v1.methodChecksums().get(key).checksumHex(),
                v2.methodChecksums().get(key).checksumHex(),
                "method-level annotation parameter change must alter that method's checksum");
        // change is on the method, not the class annotation
        assertEquals(v1.headerChecksumHex(), v2.headerChecksumHex());
    }

    @Test
    void identicalAnnotationValuesHashIdentically() {
        assertEquals(CHECKSUM.compute(annotatedClass(7, 3)).wholeFileChecksumHex(),
                CHECKSUM.compute(annotatedClass(7, 3)).wholeFileChecksumHex());
    }

    @Test
    void fieldAnnotationValueChangeChangesWholeFileButNotHeader() {
        SmartChecksum.Result v1 = CHECKSUM.compute(fieldAndParameterAnnotated(1, 1));
        SmartChecksum.Result v2 = CHECKSUM.compute(fieldAndParameterAnnotated(2, 1));

        assertNotEquals(v1.wholeFileChecksumHex(), v2.wholeFileChecksumHex(),
                "field annotation parameter change must alter the whole-file checksum");
        assertEquals(v1.headerChecksumHex(), v2.headerChecksumHex(),
                "a field change is never a CLASS_HEADER_CHANGE (legacy printClassHeader skips fields)");
    }

    @Test
    void parameterAnnotationValueChangeChangesThatMethodChecksum() {
        SmartChecksum.Result v1 = CHECKSUM.compute(fieldAndParameterAnnotated(1, 1));
        SmartChecksum.Result v2 = CHECKSUM.compute(fieldAndParameterAnnotated(1, 2));

        MethodKey key = new MethodKey("Foo", "run", "(I)V");
        assertNotEquals(v1.methodChecksums().get(key).checksumHex(),
                v2.methodChecksums().get(key).checksumHex(),
                "parameter annotation change must alter that method's checksum");
    }

    @Test
    void annotationDefaultChangeChangesWholeFileButNotTheMethodChecksum() {
        SmartChecksum.Result v1 = CHECKSUM.compute(annotationType(1));
        SmartChecksum.Result v2 = CHECKSUM.compute(annotationType(2));

        assertNotEquals(v1.wholeFileChecksumHex(), v2.wholeFileChecksumHex(),
                "annotation default value change must alter the whole-file checksum");
        MethodKey key = new MethodKey("Ann", "value", "()I");
        assertEquals(v1.methodChecksums().get(key).checksumHex(), v2.methodChecksums().get(key).checksumHex());
    }

    /** "Foo" with a field carrying @Ann(value=fieldValue) and run(int) whose parameter carries @Ann(value=parameterValue). */
    private static byte[] fieldAndParameterAnnotated(int fieldValue, int parameterValue) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "Foo", null, "java/lang/Object", null);

        FieldVisitor fv = cw.visitField(Opcodes.ACC_PRIVATE, "name", "Ljava/lang/String;", null, null);
        AnnotationVisitor fieldAnn = fv.visitAnnotation("Lcom/example/Ann;", true);
        fieldAnn.visit("value", fieldValue);
        fieldAnn.visitEnd();
        fv.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "run", "(I)V", null, null);
        AnnotationVisitor parameterAnn = mv.visitParameterAnnotation(0, "Lcom/example/Ann;", true);
        parameterAnn.visit("value", parameterValue);
        parameterAnn.visitEnd();
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    /** {@code @interface Ann { int value() default defaultValue; }} */
    private static byte[] annotationType(int defaultValue) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_ANNOTATION | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                "Ann", null, "java/lang/Object", new String[]{"java/lang/annotation/Annotation"});
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "value", "()I", null, null);
        AnnotationVisitor defaultValueVisitor = mv.visitAnnotationDefault();
        defaultValueVisitor.visit(null, defaultValue);
        defaultValueVisitor.visitEnd();
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    /**
     * A "Foo" class carrying a class-level @Ann(value=classValue) and a run() method carrying a
     * @Ann(value=methodValue). The annotation descriptor never changes; only the parameter values do.
     */
    private static byte[] annotatedClass(int classValue, int methodValue) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "Foo", null, "java/lang/Object", null);

        AnnotationVisitor classAnn = cw.visitAnnotation("Lcom/example/Ann;", true);
        classAnn.visit("value", classValue);
        classAnn.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "run", "()V", null, null);
        AnnotationVisitor methodAnn = mv.visitAnnotation("Lcom/example/Ann;", true);
        methodAnn.visit("value", methodValue);
        methodAnn.visitEnd();
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }
}
