/*
 * Statically discovers the current set of JUnit test classes under one or more class-output
 * directories, by bytecode annotation presence.
 */
package org.hyrts.next.core.select;

import org.hyrts.next.core.diff.ClassFileSource;
import org.hyrts.next.core.diff.ClasspathScanner;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TestClassDetector {

    private static final Set<String> CLASS_TEST_ANNOTATIONS = Collections.singleton(
            "Lorg/junit/runner/RunWith;");

    private static final Set<String> METHOD_TEST_ANNOTATIONS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "Lorg/junit/Test;",
            "Lorg/junit/jupiter/api/Test;",
            "Lorg/junit/jupiter/api/TestFactory;",
            "Lorg/junit/jupiter/api/RepeatedTest;",
            "Lorg/junit/jupiter/params/ParameterizedTest;")));

    /** Every class under any of {@code roots} recognized as a JUnit test class. */
    public Set<String> detect(Path... roots) throws IOException {
        return detect(Arrays.asList(roots), Collections.<Path>emptyList());
    }

    /**
     * Every class under any of {@code roots} recognized as a JUnit test class, with supertypes also
     * resolved from {@code supertypeRoots}.
     */
    public Set<String> detect(List<Path> roots, List<Path> supertypeRoots) throws IOException {
        Map<String, ClassInfo> own = scan(roots);
        Map<String, ClassInfo> scanned = scan(supertypeRoots);
        scanned.putAll(own);

        Set<String> testClasses = new LinkedHashSet<>();
        for (Map.Entry<String, ClassInfo> entry : own.entrySet()) {
            if (entry.getValue().runnable && !entry.getValue().memberClass
                    && declaresOrInheritsTestAnnotation(entry.getKey(), scanned)) {
                testClasses.add(entry.getKey());
            }
        }

        // Propagate: a @Nested member class with @Test methods makes its outermost
        // enclosing class a test class (JUnit 5 runs those tests under that container).
        for (Map.Entry<String, ClassInfo> entry : own.entrySet()) {
            ClassInfo info = entry.getValue();
            if (info.memberClass && declaresOrInheritsTestAnnotation(entry.getKey(), scanned)) {
                String outermost = resolveOutermostClass(entry.getKey(), scanned);
                if (outermost != null) {
                    ClassInfo outerInfo = scanned.get(outermost);
                    if (outerInfo != null && outerInfo.runnable && !outerInfo.memberClass) {
                        testClasses.add(outermost);
                    }
                }
            }
        }

        return testClasses;
    }

    private Map<String, ClassInfo> scan(List<Path> roots) throws IOException {
        Map<String, ClassInfo> scanned = new LinkedHashMap<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            for (ClassFileSource source : new ClasspathScanner().scan(root)) {
                scanned.put(source.className(), inspect(source.bytes()));
            }
        }
        return scanned;
    }

    /** Walks the outerClassName chain to the outermost non-member class, or null if it leaves the scan. */
    private static String resolveOutermostClass(String className, Map<String, ClassInfo> scanned) {
        Set<String> visited = new HashSet<>();
        String current = className;
        while (current != null && visited.add(current)) {
            ClassInfo info = scanned.get(current);
            if (info == null) {
                return null;
            }
            if (!info.memberClass) {
                return current;
            }
            current = info.outerClassName;
        }
        return null;
    }

    /**
     * Whether {@code className}, any superclass, or any (transitively extended/implemented)
     * interface within the scan declares a test annotation..
     */
    private static boolean declaresOrInheritsTestAnnotation(String className, Map<String, ClassInfo> scanned) {
        Set<String> visited = new HashSet<>();
        Deque<String> pending = new ArrayDeque<>();
        pending.push(className);
        while (!pending.isEmpty()) {
            String current = pending.pop();
            if (!visited.add(current)) {
                continue;
            }
            ClassInfo info = scanned.get(current);
            if (info == null) {
                continue;
            }
            if (info.declaresTestAnnotation) {
                return true;
            }
            if (info.superName != null) {
                pending.push(info.superName);
            }
            if (info.interfaceNames != null) {
                Collections.addAll(pending, info.interfaceNames);
            }
        }
        return false;
    }

    private ClassInfo inspect(byte[] classBytes) {
        ClassInfo info = new ClassInfo();
        ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(int version, int access, String name, String signature,
                              String superName, String[] interfaces) {
                info.internalName = name;
                info.runnable = (access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE)) == 0;
                info.superName = superName == null ? null : superName.replace('/', '.');
                if (interfaces != null && interfaces.length > 0) {
                    String[] dotted = new String[interfaces.length];
                    for (int i = 0; i < interfaces.length; i++) {
                        dotted[i] = interfaces[i].replace('/', '.');
                    }
                    info.interfaceNames = dotted;
                }
            }

            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                if (CLASS_TEST_ANNOTATIONS.contains(descriptor)) {
                    // ASM visits class annotations BEFORE the InnerClasses attribute,
                    // so aborting now would leave memberClass unset
                    info.declaresTestAnnotation = true;
                }
                return null;
            }

            @Override
            public void visitInnerClass(String name, String outerName, String innerName, int access) {
                if (name.equals(info.internalName) && outerName != null) {
                    info.memberClass = true;
                    info.outerClassName = outerName.replace('/', '.');
                }
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                              String signature, String[] exceptions) {
                if (info.declaresTestAnnotation) {
                    // A class-level match, with the InnerClasses attribute now behind us.
                    // We found it.
                    throw FOUND;
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                        if (METHOD_TEST_ANNOTATIONS.contains(annotationDescriptor)) {
                            info.declaresTestAnnotation = true;
                            throw FOUND;
                        }
                        return null;
                    }
                };
            }
        };
        try {
            new ClassReader(classBytes).accept(visitor,
                    ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (EarlyExit e) {
            // Expected: a test annotation was found
        }
        return info;
    }

    /** Per-class facts pass 1 collects. Pass 2 combines them across the superclass chain. */
    private static final class ClassInfo {
        private String internalName;
        private boolean declaresTestAnnotation;
        private boolean runnable;
        private boolean memberClass;
        private String outerClassName;
        private String superName;
        private String[] interfaceNames;
    }

    private static final class EarlyExit extends RuntimeException {
        private EarlyExit() {
            super(null, null, false, false);
        }
    }

    private static final EarlyExit FOUND = new EarlyExit();
}
