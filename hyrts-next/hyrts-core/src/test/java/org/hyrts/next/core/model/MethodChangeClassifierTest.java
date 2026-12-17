package org.hyrts.next.core.model;

import org.hyrts.next.core.checksum.ClassFileParser;
import org.hyrts.next.core.checksum.ClassSummary;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MethodChangeClassifierTest {

    @Test
    void classifiesEveryScopeAndOperationExceptLookupChange() {
        ClassFileParser parser = new ClassFileParser();
        ClassSummary oldSummary = parser.parse(fooClass(false));
        ClassSummary newSummary = parser.parse(fooClass(true));

        Map<MethodChangeType, Set<MethodKey>> changes = new MethodChangeClassifier().classify(oldSummary, newSummary);

        assertEquals(Collections.singleton(key("a")), get(changes, MethodChangeType.ADDED_STATIC_METHOD));
        assertEquals(Collections.singleton(key("b")), get(changes, MethodChangeType.DELETED_STATIC_METHOD));
        assertEquals(Collections.singleton(key("c")), get(changes, MethodChangeType.CHANGED_STATIC_METHOD));
        assertEquals(Collections.singleton(key("d")), get(changes, MethodChangeType.CHANGED_INSTANCE_METHOD));
        assertEquals(Collections.singleton(new MethodKey("Foo", "<init>", "()V")),
                get(changes, MethodChangeType.CHANGED_INSTANCE_INITIALIZER));
        assertEquals(Collections.singleton(new MethodKey("Foo", "<clinit>", "()V")),
                get(changes, MethodChangeType.ADDED_STATIC_INITIALIZER));

        assertTrue(get(changes, MethodChangeType.ADDED_INSTANCE_METHOD).isEmpty());
        assertTrue(get(changes, MethodChangeType.DELETED_INSTANCE_METHOD).isEmpty());
        assertTrue(get(changes, MethodChangeType.LOOKUP_CHANGE).isEmpty());
    }

    private static MethodKey key(String name) {
        return new MethodKey("Foo", name, "()V");
    }

    private static Set<MethodKey> get(Map<MethodChangeType, Set<MethodKey>> changes, MethodChangeType type) {
        return changes.getOrDefault(type, Collections.emptySet());
    }

    private static byte[] fooClass(boolean withChanges) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "Foo", null, "java/lang/Object", null);

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        if (withChanges) {
            ctor.visitInsn(Opcodes.NOP);
        }
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        if (withChanges) {
            emptyMethod(cw, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "a", false);
        }
        if (!withChanges) {
            emptyMethod(cw, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "b", false);
        }
        emptyMethod(cw, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "c", withChanges);
        emptyMethod(cw, Opcodes.ACC_PUBLIC, "d", withChanges);
        if (withChanges) {
            emptyMethod(cw, Opcodes.ACC_STATIC, "<clinit>", false);
        }

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void emptyMethod(ClassWriter cw, int access, String name, boolean withNop) {
        MethodVisitor mv = cw.visitMethod(access, name, "()V", null, null);
        mv.visitCode();
        if (withNop) {
            mv.visitInsn(Opcodes.NOP);
        }
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }
}
