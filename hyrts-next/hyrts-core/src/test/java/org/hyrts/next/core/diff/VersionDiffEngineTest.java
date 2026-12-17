package org.hyrts.next.core.diff;

import org.hyrts.next.core.checksum.ClassFileParser;
import org.hyrts.next.core.checksum.ClassSummary;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.model.ChangeSet;
import org.hyrts.next.core.model.FileChangeType;
import org.hyrts.next.core.model.MethodChangeClassifier;
import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.model.TestCoverage;
import org.hyrts.next.core.select.RtsStrategyFactory;
import org.hyrts.next.core.select.SelectionResult;
import org.hyrts.next.core.store.AuxiliaryGraphCache;
import org.hyrts.next.core.store.StateDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VersionDiffEngineTest {

    @Test
    void withoutHybridLevelAimProducesMethodChangeAndLcEntry(@TempDir Path base) throws Exception {
        ChangeSet changes = diffFooWithAddedMethod(base, Collections.emptySet());

        MethodKey addedMethod = new MethodKey("Foo", "b", "()V");
        assertEquals(Collections.singleton(addedMethod),
                changes.methodChanges(MethodChangeType.ADDED_INSTANCE_METHOD));

        MethodKey previouslyResolved = new MethodKey("FooBase", "b", "()V");
        assertEquals(2, changes.lookupChanges().size());
        assertEquals(new LinkedHashSet<>(Arrays.asList("Foo", "FooSub")), lcSubtypes(changes));
        for (ChangeSet.LcEntry lc : changes.lookupChanges()) {
            assertEquals(previouslyResolved, lc.inheritedMethod());
        }
    }

    @Test
    void addedOverrideSelectsATestThatOnlyRecordedTheInheritedMethod(@TempDir Path base) throws Exception {
        ChangeSet changes = diffFooWithAddedMethod(base, Collections.emptySet());

        Map<String, TestCoverage> coverage = Collections.singletonMap("FooUserTest",
                new TestCoverage("FooUserTest", new LinkedHashSet<>(Arrays.asList("Foo", "FooBase")),
                        Collections.singleton(new MethodKey("FooBase", "b", "()V"))));
        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(base).build();

        SelectionResult result = RtsStrategyFactory.create(config).select(changes, coverage,
                Collections.singleton("FooUserTest"), Collections.emptySet(), config);

        assertEquals(Collections.singleton("FooUserTest"), result.selectedTests());
    }

    @Test
    void hybridLevelTransformsAimAwayAndSkipsLc(@TempDir Path base) throws Exception {
        ChangeSet changes = diffFooWithAddedMethod(base,
                EnumSet.of(MethodChangeType.ADDED_INSTANCE_METHOD));

        assertTrue(changes.methodChanges(MethodChangeType.ADDED_INSTANCE_METHOD).isEmpty());
        assertTrue(changes.lookupChanges().isEmpty());
        // The owner class is still file-level changed regardless of the transformation.
        assertTrue(changes.fileChanges(FileChangeType.CHANGED_FILE).contains("Foo"));
    }

    @Test
    void extraClasspathRootWidensLookupChangeResolution(@TempDir Path base) throws Exception {
        Path oldRoot = base.resolve("old");
        Path newRoot = base.resolve("new");
        Path extraRoot = base.resolve("extra");
        Files.createDirectories(oldRoot);
        Files.createDirectories(newRoot);
        Files.createDirectories(extraRoot);

        writeClass(oldRoot, "FooBase", fooBaseClass());
        writeClass(oldRoot, "Foo", fooClass(false));
        writeClass(oldRoot, "FooSub", fooSubClass());
        writeClass(newRoot, "FooBase", fooBaseClass());
        writeClass(newRoot, "Foo", fooClass(true));
        writeClass(newRoot, "FooSub", fooSubClass());
        writeClass(extraRoot, "FooExtension", fooExtensionClass());

        ClassFileParser parser = new ClassFileParser();
        Map<String, ClassSummary> oldSnapshot = new LinkedHashMap<>();
        for (ClassFileSource source : new ClasspathScanner().scan(oldRoot)) {
            ClassSummary summary = parser.parse(source.bytes());
            oldSnapshot.put(summary.className(), summary);
        }

        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(base).build();
        VersionDiffEngine engine = new VersionDiffEngine(new ClasspathScanner(), parser,
                new MethodChangeClassifier(), new LookupChangeComputer(),
                new HybridLevelTransformer(), config);

        // "Foo" is in both sets because the changed class itself is always impacted
        // what the extra root has to add is FooExtension.
        assertEquals(new LinkedHashSet<>(Arrays.asList("Foo", "FooSub")),
                lcSubtypes(engine.diff(oldSnapshot, newRoot).changeSet()));

        Set<String> withExtraRoot = lcSubtypes(
                engine.diff(oldSnapshot, newRoot, Collections.singletonList(extraRoot)).changeSet());
        assertEquals(new LinkedHashSet<>(Arrays.asList("Foo", "FooSub", "FooExtension")), withExtraRoot);
    }

    @Test
    void unreadableClassInAnExtraRootIsSkipped(@TempDir Path base) throws Exception {
        Path oldRoot = base.resolve("old");
        Path newRoot = base.resolve("new");
        Path extraRoot = base.resolve("extra");
        Files.createDirectories(oldRoot);
        Files.createDirectories(newRoot);
        Files.createDirectories(extraRoot);
        writeClass(oldRoot, "FooBase", fooBaseClass());
        writeClass(oldRoot, "Foo", fooClass(false));
        writeClass(newRoot, "FooBase", fooBaseClass());
        writeClass(newRoot, "Foo", fooClass(true));
        writeClass(extraRoot, "FooExtension", fooExtensionClass());
        // Valid magic and version, then a constant pool entry with an unknown tag
        Files.write(extraRoot.resolve("Broken.class"),
                new byte[]{(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, 52, 0, 2, 99});

        ClassFileParser parser = new ClassFileParser();
        Map<String, ClassSummary> oldSnapshot = new LinkedHashMap<>();
        for (ClassFileSource source : new ClasspathScanner().scan(oldRoot)) {
            ClassSummary summary = parser.parse(source.bytes());
            oldSnapshot.put(summary.className(), summary);
        }
        VersionDiffEngine engine = new VersionDiffEngine(new ClasspathScanner(), parser,
                new MethodChangeClassifier(), new LookupChangeComputer(),
                new HybridLevelTransformer(), HyRtsConfig.builder().stateDirectory(base).build());

        assertTrue(lcSubtypes(engine.diff(oldSnapshot, newRoot, Collections.singletonList(extraRoot))
                .changeSet()).contains("FooExtension"));
    }

    @Test
    void auxiliaryJarCacheServesTheSecondDiffWithoutRescanning(@TempDir Path base) throws Exception {
        Path oldRoot = base.resolve("old");
        Path newRoot = base.resolve("new");
        Files.createDirectories(oldRoot);
        Files.createDirectories(newRoot);
        writeClass(oldRoot, "FooBase", fooBaseClass());
        writeClass(oldRoot, "Foo", fooClass(false));
        writeClass(oldRoot, "FooSub", fooSubClass());
        writeClass(newRoot, "FooBase", fooBaseClass());
        writeClass(newRoot, "Foo", fooClass(true));
        writeClass(newRoot, "FooSub", fooSubClass());

        Path jar = base.resolve("dep.jar");
        writeJar(jar, "FooExtension.class", fooExtensionClass());

        ClassFileParser parser = new ClassFileParser();
        Map<String, ClassSummary> oldSnapshot = new LinkedHashMap<>();
        for (ClassFileSource source : new ClasspathScanner().scan(oldRoot)) {
            ClassSummary summary = parser.parse(source.bytes());
            oldSnapshot.put(summary.className(), summary);
        }

        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(base).build();
        StateDirectory stateDir = new StateDirectory(base.resolve("state"));
        AuxiliaryGraphCache cache = new AuxiliaryGraphCache(stateDir);
        CountingScanner scanner = new CountingScanner(jar);
        VersionDiffEngine engine = new VersionDiffEngine(scanner, parser,
                new MethodChangeClassifier(), new LookupChangeComputer(),
                new HybridLevelTransformer(), config, cache);

        Set<String> expected = new LinkedHashSet<>(Arrays.asList("Foo", "FooSub", "FooExtension"));
        Set<String> first = lcSubtypes(
                engine.diff(oldSnapshot, newRoot, Collections.singletonList(jar)).changeSet());
        assertEquals(expected, first);
        assertEquals(1, scanner.jarScans, "first diff is a cache miss -> jar scanned once");
        assertTrue(Files.exists(stateDir.auxCacheDir()), "cache dir created on the miss");

        Set<String> second = lcSubtypes(
                engine.diff(oldSnapshot, newRoot, Collections.singletonList(jar)).changeSet());
        assertEquals(first, second, "cached path yields an identical inheritance graph");
        assertEquals(1, scanner.jarScans, "second diff is a cache hit -> jar not rescanned");
    }

    private static void writeJar(Path jar, String entryName, byte[] bytes) throws IOException {
        try (OutputStream fos = Files.newOutputStream(jar);
             JarOutputStream jos = new JarOutputStream(fos)) {
            jos.putNextEntry(new ZipEntry(entryName));
            jos.write(bytes);
            jos.closeEntry();
        }
    }

    private static final class CountingScanner extends ClasspathScanner {
        private final Path jar;
        int jarScans = 0;

        CountingScanner(Path jar) {
            this.jar = jar;
        }

        @Override
        public List<ClassFileSource> scan(Path root) throws IOException {
            if (root.equals(jar)) {
                jarScans++;
            }
            return super.scan(root);
        }
    }

    @Test
    void everyNewRootIsDiffedNotJustTheFirst(@TempDir Path base) throws Exception {
        Path oldMain = base.resolve("old/classes");
        Path oldTest = base.resolve("old/test-classes");
        Path newMain = base.resolve("new/classes");
        Path newTest = base.resolve("new/test-classes");
        for (Path dir : Arrays.asList(oldMain, oldTest, newMain, newTest)) {
            Files.createDirectories(dir);
        }

        // Main output is byte-identical across versions, only the test class's body changes
        writeClass(oldMain, "Foo", fooClass(false));
        writeClass(newMain, "Foo", fooClass(false));
        writeClass(oldTest, "FooTest", fooTestClass(false));
        writeClass(newTest, "FooTest", fooTestClass(true));

        ClassFileParser parser = new ClassFileParser();
        Map<String, ClassSummary> oldSnapshot = new LinkedHashMap<>();
        for (Path root : Arrays.asList(oldMain, oldTest)) {
            for (ClassFileSource source : new ClasspathScanner().scan(root)) {
                ClassSummary summary = parser.parse(source.bytes());
                oldSnapshot.put(summary.className(), summary);
            }
        }

        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(base).build();
        VersionDiffEngine engine = new VersionDiffEngine(new ClasspathScanner(), parser,
                new MethodChangeClassifier(), new LookupChangeComputer(),
                new HybridLevelTransformer(), config);

        // the test-class change is invisible
        assertTrue(engine.diff(oldSnapshot, newMain).changeSet()
                .fileChanges(FileChangeType.CHANGED_FILE).isEmpty());

        VersionDiffEngine.Result result = engine.diff(oldSnapshot,
                Arrays.asList(newMain, newTest, base.resolve("new/does-not-exist")),
                Collections.<Path>emptyList());
        assertEquals(Collections.singleton("FooTest"),
                result.changeSet().fileChanges(FileChangeType.CHANGED_FILE));
        assertEquals(Collections.singleton(new MethodKey("FooTest", "test", "()V")),
                result.changeSet().methodChanges(MethodChangeType.CHANGED_INSTANCE_METHOD));
        assertTrue(result.newSnapshot().containsKey("FooTest"));
    }

    @Test
    void classAnnotationChangeIsClassHeaderChange(@TempDir Path base) throws Exception {
        ChangeSet changes = diffSingleClass(base,
                widgetClass(Opcodes.ACC_PUBLIC, false, true, false),
                widgetClass(Opcodes.ACC_PUBLIC, true, true, false));

        assertEquals(Collections.singleton("Widget"),
                changes.fileChanges(FileChangeType.CLASS_HEADER_CHANGE));
        assertTrue(changes.fileChanges(FileChangeType.CHANGED_FILE).isEmpty());
        assertTrue(changes.methodChanges(MethodChangeType.CHANGED_INSTANCE_METHOD).isEmpty());
    }

    @Test
    void accessFlagChangeIsClassHeaderChange(@TempDir Path base) throws Exception {
        ChangeSet changes = diffSingleClass(base,
                widgetClass(Opcodes.ACC_PUBLIC, false, true, false),
                widgetClass(Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, false, true, false));

        assertEquals(Collections.singleton("Widget"),
                changes.fileChanges(FileChangeType.CLASS_HEADER_CHANGE));
        assertTrue(changes.fileChanges(FileChangeType.CHANGED_FILE).isEmpty());
    }

    @Test
    void methodBodyChangeStaysChangedFile(@TempDir Path base) throws Exception {
        ChangeSet changes = diffSingleClass(base,
                widgetClass(Opcodes.ACC_PUBLIC, false, true, false),
                widgetClass(Opcodes.ACC_PUBLIC, false, false, false));

        assertTrue(changes.fileChanges(FileChangeType.CLASS_HEADER_CHANGE).isEmpty());
        assertEquals(Collections.singleton("Widget"),
                changes.fileChanges(FileChangeType.CHANGED_FILE));
        assertEquals(Collections.singleton(new MethodKey("Widget", "value", "()I")),
                changes.methodChanges(MethodChangeType.CHANGED_INSTANCE_METHOD));
    }

    @Test
    void fieldOnlyChangeStaysChangedFile(@TempDir Path base) throws Exception {
        ChangeSet changes = diffSingleClass(base,
                widgetClass(Opcodes.ACC_PUBLIC, false, true, false),
                widgetClass(Opcodes.ACC_PUBLIC, false, true, true));

        assertTrue(changes.fileChanges(FileChangeType.CLASS_HEADER_CHANGE).isEmpty());
        assertEquals(Collections.singleton("Widget"),
                changes.fileChanges(FileChangeType.CHANGED_FILE));
    }

    private static byte[] widgetClass(int access, boolean annotated, boolean bodyReturnsOne,
                                       boolean withField) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, access, "Widget", null, "java/lang/Object", null);
        if (annotated) {
            cw.visitAnnotation("Ljava/lang/Deprecated;", true).visitEnd();
        }
        if (withField) {
            cw.visitField(Opcodes.ACC_PRIVATE, "f", "I", null, null).visitEnd();
        }
        writeDefaultConstructor(cw);

        MethodVisitor value = cw.visitMethod(Opcodes.ACC_PUBLIC, "value", "()I", null, null);
        value.visitCode();
        value.visitInsn(bodyReturnsOne ? Opcodes.ICONST_1 : Opcodes.ICONST_2);
        value.visitInsn(Opcodes.IRETURN);
        value.visitMaxs(1, 1);
        value.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static ChangeSet diffSingleClass(Path base, byte[] oldBytes, byte[] newBytes)
            throws IOException {
        Path oldRoot = base.resolve("old");
        Path newRoot = base.resolve("new");
        Files.createDirectories(oldRoot);
        Files.createDirectories(newRoot);
        writeClass(oldRoot, "Widget", oldBytes);
        writeClass(newRoot, "Widget", newBytes);

        ClassFileParser parser = new ClassFileParser();
        Map<String, ClassSummary> oldSnapshot = new LinkedHashMap<>();
        for (ClassFileSource source : new ClasspathScanner().scan(oldRoot)) {
            ClassSummary summary = parser.parse(source.bytes());
            oldSnapshot.put(summary.className(), summary);
        }

        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(base).build();
        VersionDiffEngine engine = new VersionDiffEngine(new ClasspathScanner(), parser,
                new MethodChangeClassifier(), new LookupChangeComputer(),
                new HybridLevelTransformer(), config);

        return engine.diff(oldSnapshot, newRoot).changeSet();
    }

    private static byte[] fooTestClass(boolean changedBody) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "FooTest", null, "java/lang/Object", null);
        writeDefaultConstructor(cw);

        MethodVisitor test = cw.visitMethod(Opcodes.ACC_PUBLIC, "test", "()V", null, null);
        test.visitCode();
        if (changedBody) {
            test.visitTypeInsn(Opcodes.NEW, "Foo");
            test.visitInsn(Opcodes.POP);
        }
        test.visitInsn(Opcodes.RETURN);
        test.visitMaxs(2, 1);
        test.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static Set<String> lcSubtypes(ChangeSet changes) {
        Set<String> result = new LinkedHashSet<>();
        for (ChangeSet.LcEntry entry : changes.lookupChanges()) {
            result.add(entry.subtype());
        }
        return result;
    }

    private static byte[] fooExtensionClass() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "FooExtension", null, "Foo", null);
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "Foo", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static ChangeSet diffFooWithAddedMethod(Path base, Set<MethodChangeType> hybridLevel)
            throws IOException {
        Path oldRoot = base.resolve("old");
        Path newRoot = base.resolve("new");
        Files.createDirectories(oldRoot);
        Files.createDirectories(newRoot);

        writeClass(oldRoot, "FooBase", fooBaseClass());
        writeClass(oldRoot, "Foo", fooClass(false));
        writeClass(oldRoot, "FooSub", fooSubClass());
        writeClass(newRoot, "FooBase", fooBaseClass());
        writeClass(newRoot, "Foo", fooClass(true));
        writeClass(newRoot, "FooSub", fooSubClass());

        ClassFileParser parser = new ClassFileParser();
        Map<String, ClassSummary> oldSnapshot = new LinkedHashMap<>();
        for (ClassFileSource source : new ClasspathScanner().scan(oldRoot)) {
            ClassSummary summary = parser.parse(source.bytes());
            oldSnapshot.put(summary.className(), summary);
        }

        HyRtsConfig config = HyRtsConfig.builder()
                .stateDirectory(base)
                .hybridLevel(hybridLevel)
                .build();
        VersionDiffEngine engine = new VersionDiffEngine(new ClasspathScanner(), parser,
                new MethodChangeClassifier(), new LookupChangeComputer(),
                new HybridLevelTransformer(), config);

        return engine.diff(oldSnapshot, newRoot).changeSet();
    }

    private static void writeClass(Path dir, String className, byte[] bytes) throws IOException {
        Files.write(dir.resolve(className + ".class"), bytes);
    }

    private static byte[] fooClass(boolean withAddedMethod) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "Foo", null, "FooBase", null);
        writeConstructorCalling(cw, "FooBase");

        MethodVisitor a = cw.visitMethod(Opcodes.ACC_PUBLIC, "a", "()V", null, null);
        a.visitCode();
        a.visitInsn(Opcodes.RETURN);
        a.visitMaxs(0, 0);
        a.visitEnd();

        if (withAddedMethod) {
            MethodVisitor b = cw.visitMethod(Opcodes.ACC_PUBLIC, "b", "()V", null, null);
            b.visitCode();
            b.visitInsn(Opcodes.RETURN);
            b.visitMaxs(0, 0);
            b.visitEnd();
        }

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] fooBaseClass() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "FooBase", null, "java/lang/Object", null);
        writeDefaultConstructor(cw);

        MethodVisitor b = cw.visitMethod(Opcodes.ACC_PUBLIC, "b", "()V", null, null);
        b.visitCode();
        b.visitInsn(Opcodes.RETURN);
        b.visitMaxs(0, 0);
        b.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] fooSubClass() {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "FooSub", null, "Foo", null);
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "Foo", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void writeDefaultConstructor(ClassWriter cw) {
        writeConstructorCalling(cw, "java/lang/Object");
    }

    private static void writeConstructorCalling(ClassWriter cw, String superName) {
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();
    }
}
