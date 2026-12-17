package org.hyrts.next.core.checksum;

import org.hyrts.next.core.model.MethodChangeClassifier;
import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.model.MethodKey;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChecksumBlindSpotTest {

    private final ClassFileParser parser = new ClassFileParser();

    @Test
    void aPrivateInstanceMethodsBodyChangesTheWholeFileChecksum() {
        String before = parser.parse(sample(false, false)).contentHash();
        String after = parser.parse(sample(true, false)).contentHash();

        assertNotEquals(before, after, "a private method body edit must not be invisible");
    }

    @Test
    void aPrivateInstanceMethodsBodyChangeIsClassifiedAsChangedInstanceMethod() {
        ClassSummary before = parser.parse(sample(false, false));
        ClassSummary after = parser.parse(sample(true, false));

        Map<MethodChangeType, Set<MethodKey>> changes = new MethodChangeClassifier().classify(before, after);

        assertEquals(Collections.singleton(new MethodKey("Sample", "helper", "()V")),
                changes.getOrDefault(MethodChangeType.CHANGED_INSTANCE_METHOD, Collections.emptySet()));
    }

    @Test
    void aPrivateInstanceMethodIsStillNotOverridable() {
        ClassSummary summary = parser.parse(sample(false, false));

        assertTrue(summary.overridableInstanceMethods().stream().noneMatch(m -> m.name().equals("helper")),
                "private methods are not virtual: " + summary.overridableInstanceMethods());
    }

    @Test
    void aFieldDeclarationWithNoInitialiserChangesTheWholeFileChecksum() {
        String without = parser.parse(sample(false, false)).contentHash();
        String with = parser.parse(sample(false, true)).contentHash();

        assertNotEquals(without, with, "a field declaration must not be invisible");
    }

    @Test
    void aFieldDeclarationDoesNotChangeTheHeaderChecksum() {
        assertEquals(headerChecksumOf(sample(false, false)), headerChecksumOf(sample(false, true)));
    }

    private static String headerChecksumOf(byte[] classBytes) {
        CanonicalizingClassVisitor visitor =
                new CanonicalizingClassVisitor(Sha256ChecksumFunction.FACTORY);
        new org.objectweb.asm.ClassReader(classBytes)
                .accept(visitor, org.objectweb.asm.ClassReader.SKIP_DEBUG);
        return visitor.headerChecksumHex();
    }

    /**
     * `Sample` with a private instance method whose body varies, and an optional field that has no
     * initializer
     */
    private static byte[] sample(boolean changedPrivateBody, boolean withExtraField) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "Sample", null, "java/lang/Object", null);

        if (withExtraField) {
            cw.visitField(Opcodes.ACC_PUBLIC, "declaredButNotInitialised", "I", null, null).visitEnd();
        }

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor helper = cw.visitMethod(Opcodes.ACC_PRIVATE, "helper", "()V", null, null);
        helper.visitCode();
        if (changedPrivateBody) {
            helper.visitInsn(Opcodes.NOP);
        }
        helper.visitInsn(Opcodes.RETURN);
        helper.visitMaxs(0, 0);
        helper.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }
}
