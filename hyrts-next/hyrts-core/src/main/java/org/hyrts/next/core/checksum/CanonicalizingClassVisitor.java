/*
 * ASM ClassVisitor that produces a byte representation of a class/method for hashing.
 * Strips debug info (source file, line numbers, local variable tables) and normalizes ordering
 * so semantically identical bytecode always hashes identically.
 */
package org.hyrts.next.core.checksum;

import org.hyrts.next.core.model.MethodKey;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

public final class CanonicalizingClassVisitor extends ClassVisitor {

    private final ChecksumFunction.Factory checksumFunctionFactory;
    private final ChecksumFunction headerChecksum;
    private final Map<MethodKey, MethodChecksum> methodChecksums = new TreeMap<>();

    private String className;
    private String superName;
    private List<String> interfaces = Collections.emptyList();
    private String headerChecksumHex;
    private String wholeFileChecksumHex;

    public CanonicalizingClassVisitor(ChecksumFunction.Factory checksumFunctionFactory) {
        super(Opcodes.ASM9);
        this.checksumFunctionFactory = checksumFunctionFactory;
        this.headerChecksum = checksumFunctionFactory.newInstance();
    }

    @Override
    public void visit(int version, int access, String name, String signature, String superInternalName,
                       String[] interfaceInternalNames) {
        this.className = internalToDotted(name);
        this.superName = superInternalName == null ? null : internalToDotted(superInternalName);
        this.interfaces = interfaceInternalNames == null || interfaceInternalNames.length == 0
                ? Collections.emptyList()
                : Arrays.stream(interfaceInternalNames).map(CanonicalizingClassVisitor::internalToDotted)
                        .collect(Collectors.toList());

        headerChecksum.update(access);
        headerChecksum.update(name);
        headerChecksum.update(signature == null ? "" : signature);
        headerChecksum.update(superInternalName == null ? "" : superInternalName);
        for (String iface : this.interfaces) {
            headerChecksum.update(iface);
        }
    }

    @Override
    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
        headerChecksum.update(descriptor);
        headerChecksum.update(visible ? 1 : 0);
        return new ChecksummingAnnotationVisitor(headerChecksum);
    }

    private final Set<String> fieldDeclarations = new TreeSet<>();

    private final Set<String> annotationDefaults = new TreeSet<>();

    @Override
    public FieldVisitor visitField(int access, String name, String descriptor, String signature,
                                    Object value) {
        String declaration = access + " " + name + " " + descriptor + " "
                + (signature == null ? "" : signature) + " " + (value == null ? "" : value);
        return new FieldVisitor(Opcodes.ASM9) {
            private ChecksumFunction annotations;

            @Override
            public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                if (annotations == null) {
                    annotations = checksumFunctionFactory.newInstance();
                }
                annotations.update(annotationDescriptor);
                annotations.update(visible ? 1 : 0);
                return new ChecksummingAnnotationVisitor(annotations);
            }

            @Override
            public void visitEnd() {
                // An unannotated field keeps its old string, so its class's checksum is unchanged.
                fieldDeclarations.add(annotations == null ? declaration
                        : declaration + " @" + annotations.digestHex());
            }
        };
    }

    @Override
    public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                                      String[] exceptions) {
        boolean isStatic = (access & Opcodes.ACC_STATIC) != 0;
        boolean isPrivate = (access & Opcodes.ACC_PRIVATE) != 0;

        ChecksumFunction methodFn = checksumFunctionFactory.newInstance();
        methodFn.update(access);
        methodFn.update(name);
        methodFn.update(descriptor);
        methodFn.update(signature == null ? "" : signature);
        if (exceptions != null && exceptions.length > 0) {
            String[] sorted = exceptions.clone();
            Arrays.sort(sorted);
            for (String exception : sorted) {
                methodFn.update(exception);
            }
        }

        MethodKey key = new MethodKey(className, name, descriptor);
        return new MethodBodyCanonicalizer(methodFn, isStatic, isPrivate, key);
    }

    @Override
    public void visitEnd() {
        headerChecksumHex = headerChecksum.digestHex();
        ChecksumFunction wholeFileFn = checksumFunctionFactory.newInstance();
        wholeFileFn.update(headerChecksumHex);
        for (String field : fieldDeclarations) {
            wholeFileFn.update(field);
        }
        for (String annotationDefault : annotationDefaults) {
            wholeFileFn.update(annotationDefault);
        }
        for (MethodChecksum method : methodChecksums.values()) {
            wholeFileFn.update(method.checksumHex());
        }
        wholeFileChecksumHex = wholeFileFn.digestHex();
    }

    public String className() {
        return className;
    }

    public String superName() {
        return superName;
    }

    public List<String> interfaces() {
        return interfaces;
    }

    public String headerChecksumHex() {
        return headerChecksumHex;
    }

    public String wholeFileChecksumHex() {
        return wholeFileChecksumHex;
    }

    public Map<MethodKey, MethodChecksum> methodChecksums() {
        return methodChecksums;
    }

    private final class MethodBodyCanonicalizer extends MethodVisitor {
        private final ChecksumFunction fn;
        private final boolean isStatic;
        private final boolean isPrivate;
        private final MethodKey key;
        private final Map<Label, Integer> labelIds = new IdentityHashMap<>();
        private ChecksumFunction annotationDefault;

        MethodBodyCanonicalizer(ChecksumFunction fn, boolean isStatic, boolean isPrivate, MethodKey key) {
            super(Opcodes.ASM9);
            this.fn = fn;
            this.isStatic = isStatic;
            this.isPrivate = isPrivate;
            this.key = key;
        }

        private int labelId(Label label) {
            return labelIds.computeIfAbsent(label, l -> labelIds.size());
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            fn.update(descriptor);
            fn.update(visible ? 1 : 0);
            return new ChecksummingAnnotationVisitor(fn);
        }

        @Override
        public AnnotationVisitor visitParameterAnnotation(int parameter, String descriptor, boolean visible) {
            fn.update(parameter);
            fn.update(descriptor);
            fn.update(visible ? 1 : 0);
            return new ChecksummingAnnotationVisitor(fn);
        }

        /** Hashed apart from the method; see the annotationDefaults field. */
        @Override
        public AnnotationVisitor visitAnnotationDefault() {
            annotationDefault = checksumFunctionFactory.newInstance();
            return new ChecksummingAnnotationVisitor(annotationDefault);
        }

        @Override
        public void visitInsn(int opcode) {
            fn.update(opcode);
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            fn.update(opcode);
            fn.update(operand);
        }

        @Override
        public void visitVarInsn(int opcode, int var) {
            fn.update(opcode);
            fn.update(var);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            fn.update(opcode);
            fn.update(type);
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            fn.update(opcode);
            fn.update(owner);
            fn.update(name);
            fn.update(descriptor);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            fn.update(opcode);
            fn.update(owner);
            fn.update(name);
            fn.update(descriptor);
            fn.update(isInterface ? 1 : 0);
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrapMethodHandle,
                                            Object... bootstrapMethodArguments) {
            fn.update(name);
            fn.update(descriptor);
            fn.update(bootstrapMethodHandle.toString());
            for (Object arg : bootstrapMethodArguments) {
                fn.update(String.valueOf(arg));
            }
        }

        @Override
        public void visitJumpInsn(int opcode, Label label) {
            fn.update(opcode);
            fn.update(labelId(label));
        }

        @Override
        public void visitLdcInsn(Object value) {
            fn.update(String.valueOf(value));
        }

        @Override
        public void visitIincInsn(int var, int increment) {
            fn.update(var);
            fn.update(increment);
        }

        @Override
        public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) {
            fn.update(min);
            fn.update(max);
            fn.update(labelId(dflt));
            for (Label label : labels) {
                fn.update(labelId(label));
            }
        }

        @Override
        public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) {
            fn.update(labelId(dflt));
            for (int i = 0; i < keys.length; i++) {
                fn.update(keys[i]);
                fn.update(labelId(labels[i]));
            }
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
            fn.update(descriptor);
            fn.update(numDimensions);
        }

        @Override
        public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
            fn.update(labelId(start));
            fn.update(labelId(end));
            fn.update(labelId(handler));
            fn.update(type == null ? "" : type);
        }

        @Override
        public void visitEnd() {
            methodChecksums.put(key, new MethodChecksum(fn.digestHex(), isStatic, isPrivate));
            if (annotationDefault != null) {
                annotationDefaults.add(key.name() + key.descriptor() + " " + annotationDefault.digestHex());
            }
        }
    }

    /**
     * Folds an annotation's element-value pairs into a ChecksumFunction, recursively for nested
     * annotations and arrays. Values are visited in class-file (declaration) order, which is stable
     * across recompiles of unchanged source.
     */
    private final class ChecksummingAnnotationVisitor extends AnnotationVisitor {
        private final ChecksumFunction fn;

        ChecksummingAnnotationVisitor(ChecksumFunction fn) {
            super(Opcodes.ASM9);
            this.fn = fn;
        }

        @Override
        public void visit(String name, Object value) {
            fn.update(name == null ? "" : name);
            updateValue(value);
        }

        @Override
        public void visitEnum(String name, String descriptor, String value) {
            fn.update(name == null ? "" : name);
            fn.update("E:" + descriptor + ":" + value);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String name, String descriptor) {
            fn.update(name == null ? "" : name);
            fn.update("A:" + descriptor);
            return this;
        }

        @Override
        public AnnotationVisitor visitArray(String name) {
            fn.update(name == null ? "" : name);
            fn.update("[");
            return this;
        }

        private void updateValue(Object value) {
            if (value == null) {
                fn.update("null");
            } else if (value instanceof Type) {
                fn.update("T:" + ((Type) value).getDescriptor());
            } else if (value instanceof byte[]) {
                fn.update("[B" + Arrays.toString((byte[]) value));
            } else if (value instanceof boolean[]) {
                fn.update("[Z" + Arrays.toString((boolean[]) value));
            } else if (value instanceof char[]) {
                fn.update("[C" + Arrays.toString((char[]) value));
            } else if (value instanceof short[]) {
                fn.update("[S" + Arrays.toString((short[]) value));
            } else if (value instanceof int[]) {
                fn.update("[I" + Arrays.toString((int[]) value));
            } else if (value instanceof long[]) {
                fn.update("[J" + Arrays.toString((long[]) value));
            } else if (value instanceof float[]) {
                fn.update("[F" + Arrays.toString((float[]) value));
            } else if (value instanceof double[]) {
                fn.update("[D" + Arrays.toString((double[]) value));
            } else {
                fn.update(value.getClass().getName() + ":" + value);
            }
        }
    }

    private static String internalToDotted(String internalName) {
        return internalName.replace('/', '.');
    }
}
