package org.hyrts.next.agent.instrument;

import com.example.fixture.AccessConsumer;
import com.example.fixture.AccessField;
import com.example.fixture.AccessLiteral;
import com.example.fixture.AccessService;
import com.example.fixture.Branchy;
import com.example.fixture.RtBase;
import com.example.fixture.RtSub;
import com.example.fixture.Sample;
import org.hyrts.next.agent.rt.CoverageSnapshot;
import org.hyrts.next.agent.rt.InMemoryCoverageCollector;
import org.hyrts.next.agent.rt.TestLifecycleBridge;
import org.hyrts.next.agent.rt.Tracer;
import org.hyrts.next.core.config.CoverageLevel;
import org.hyrts.next.core.model.BlockKey;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.util.HyRtsException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class CoverageTransformerTest {

    private static final String SAMPLE_CLASS_NAME = Sample.class.getName();
    private static final String SAMPLE_INTERNAL_NAME = SAMPLE_CLASS_NAME.replace('.', '/');

    private final CoverageTransformer transformer = transformerFor(CoverageLevel.CLASS);

    private static CoverageTransformer transformerFor(CoverageLevel level) {
        ClassFilter classFilter = new ClassFilter();
        return new CoverageTransformer(classFilter,
                InstrumentationStrategyFactory.create(level, classFilter));
    }

    @AfterEach
    public void uninstall() {
        Tracer.uninstall();
    }

    @Test
    public void skipsFilteredClassesWithoutTouchingTheBytes() {
        byte[] result = transformer.transform(getClass().getClassLoader(), "org/junit/Test", null, null,
                new byte[0]);
        assertNull(result);
    }

    @Test
    public void instrumentedClassReportsClassCoverageWhenRun() throws Exception {
        Set<String> covered = runSample(transformer).classes();
        assertTrue(covered.contains(SAMPLE_CLASS_NAME));
    }

    @Test
    public void recordsAccessedClassesNotJustRunningOnes() throws Exception {
        Set<String> covered = runAccessConsumer(transformer).classes();
        assertTrue(covered.contains(AccessConsumer.class.getName()), "own method body probe");
        assertTrue(covered.contains(AccessService.class.getName()), "INVOKEINTERFACE owner");
        assertTrue(covered.contains(AccessField.class.getName()), "GETSTATIC owner");
        assertTrue(covered.contains(AccessLiteral.class.getName()), "LDC class-literal");
        assertFalse(covered.contains("java.lang.System"), "filtered JDK access must not be recorded");
    }

    @Test
    public void methodLevelRecordsTheMethodsThatActuallyRan() throws Exception {
        CoverageSnapshot covered = runSample(transformerFor(CoverageLevel.METH));

        assertTrue(covered.methods().contains(new MethodKey(SAMPLE_CLASS_NAME, "touch", "()V")),
                "the invoked method");
        assertTrue(covered.methods().contains(new MethodKey(SAMPLE_CLASS_NAME, "<init>", "()V")),
                "constructors are probed too");
        assertTrue(covered.classes().contains(SAMPLE_CLASS_NAME),
                "and the class set is still derived from those owners");
    }

    @Test
    public void methodLevelRecordsAccessesAsTheAccessedClassesClinit() throws Exception {
        CoverageSnapshot covered = runAccessConsumer(transformerFor(CoverageLevel.METH));

        assertTrue(covered.methods().contains(
                new MethodKey(AccessService.class.getName(), "<clinit>", "()V")), "INVOKEINTERFACE owner");
        assertTrue(covered.methods().contains(
                new MethodKey(AccessField.class.getName(), "<clinit>", "()V")), "GETSTATIC owner");
        assertTrue(covered.methods().contains(
                new MethodKey(AccessLiteral.class.getName(), "<clinit>", "()V")), "LDC class-literal");
    }

    @Test
    public void bothLevelsProduceTheSameClassLevelDependencies() throws Exception {
        Set<String> atClassLevel = runAccessConsumer(transformerFor(CoverageLevel.CLASS)).classes();
        Set<String> atMethodLevel = runAccessConsumer(transformerFor(CoverageLevel.METH)).classes();

        assertEquals(atClassLevel, atMethodLevel);
        assertTrue(atClassLevel.contains(AccessService.class.getName()), "and neither of them is empty");
    }

    @Test
    public void unimplementedCoverageLevelsAreRejectedInsteadOfSilentlyDegrading() {
        HyRtsException e = assertThrows(HyRtsException.class,
                () -> InstrumentationStrategyFactory.create(CoverageLevel.BRANCH, new ClassFilter()));
        assertTrue(e.getMessage().contains("BRANCH"));
    }

    @Test
    public void blockLevelRecordsOnlyTheBlocksThatActuallyRan() throws Exception {
        MethodKey pick = new MethodKey(Branchy.class.getName(), "pick", "(I)Ljava/lang/String;");

        Set<BlockKey> takenArm = runBranchy(1).blocks();
        Set<BlockKey> otherArm = runBranchy(-1).blocks();

        assertTrue(takenArm.contains(new BlockKey(pick, 0)), "the method entry block always runs");
        assertNotEquals(takenArm, otherArm, "different inputs must cover different blocks");
        assertFalse(takenArm.containsAll(blocksOf(otherArm, pick)),
                "and neither run may cover all of pick's blocks");
    }

    /** BLOCK is a SUPERSET of METH, not a replacement */
    @Test
    public void blockLevelStillRecordsEverythingMethodLevelDoes() throws Exception {
        CoverageSnapshot atBlockLevel = runBranchy(1);
        CoverageSnapshot atMethodLevel = runBranchy(1, CoverageLevel.METH);

        assertFalse(atMethodLevel.methods().isEmpty(), "the METH baseline is not vacuous");
        assertTrue(atMethodLevel.blocks().isEmpty(), "and it records no blocks");
        assertTrue(atBlockLevel.methods().containsAll(atMethodLevel.methods()));
        assertEquals(atMethodLevel.classes(), atBlockLevel.classes());
    }

    @Test
    public void probesAtAnExceptionHandlerHeadStillVerify() throws Exception {
        MethodKey guarded = new MethodKey(Branchy.class.getName(), "guarded", "(Z)Ljava/lang/String;");

        Set<BlockKey> thrown = runBranchy(1, CoverageLevel.BLOCK, true).blocks();

        assertTrue(thrown.contains(new BlockKey(guarded, 0)));
        assertTrue(blocksOf(thrown, guarded).size() > 1, "the handler's own block ran too");
    }

    private static Set<BlockKey> blocksOf(Set<BlockKey> blocks, MethodKey method) {
        Set<BlockKey> owned = new java.util.LinkedHashSet<>();
        for (BlockKey block : blocks) {
            if (block.method().equals(method)) {
                owned.add(block);
            }
        }
        return owned;
    }

    private CoverageSnapshot runBranchy(int input) throws Exception {
        return runBranchy(input, CoverageLevel.BLOCK);
    }

    private CoverageSnapshot runBranchy(int input, CoverageLevel level) throws Exception {
        return runBranchy(input, level, false);
    }

    /** Instruments Branchy at {@code level}, then calls pick(input) and guarded(fail) on it */
    private CoverageSnapshot runBranchy(int input, CoverageLevel level, boolean fail) throws Exception {
        String name = Branchy.class.getName();
        String internal = name.replace('.', '/');
        byte[] instrumented = transformerFor(level).transform(getClass().getClassLoader(), internal,
                null, null, readClassBytes(internal));
        assertNotNull(instrumented);

        Tracer.install(new InMemoryCoverageCollector());
        TestLifecycleBridge.testClassStarted("DummyTest");

        ByteClassLoader loader = new ByteClassLoader(getClass().getClassLoader());
        Class<?> transformed = loader.define(name, instrumented);
        Object instance = transformed.getDeclaredConstructor().newInstance();
        transformed.getMethod("pick", int.class).invoke(instance, input);
        transformed.getMethod("guarded", boolean.class).invoke(instance, fail);

        return TestLifecycleBridge.testClassFinished("DummyTest");
    }

    /**
     * traceRTInfo: RtSub inherits RtBase.inherited() without overriding it, so the method that runs
     * is RtBase's and the ordinary probe can only record RtBase#inherited()V. The RT probe adds the
     * receiver's runtime type as a second entry - which is the form a lookup change <RtSub,
     * RtBase.inherited()> is matched against.
     */
    @Test
    public void traceRTInfoRecordsTheReceiversRuntimeTypeForAnInheritedMethod() throws Exception {
        Set<MethodKey> covered = runRtSub(true).methods();

        assertTrue(covered.contains(new MethodKey(RtBase.class.getName(), "inherited", "()V")),
                "the declaring type, from the ordinary method probe");
        assertTrue(covered.contains(new MethodKey(RtSub.class.getName(), "inherited", "()V")),
                "the receiver's runtime type, from the RT probe");
    }

    /**
     * The early-out. RtSub overrides overridden(), so when RtSub's own body runs the receiver type
     * IS the declaring type and no RT entry should be produced - otherwise every instance-method
     * call in the program would double its coverage records.
     */
    @Test
    public void traceRTInfoRecordsNothingExtraWhenTheReceiverIsTheDeclaringType() throws Exception {
        Set<MethodKey> covered = runRtSub(true).methods();

        assertTrue(covered.contains(new MethodKey(RtSub.class.getName(), "overridden", "()V")),
                "the overriding method itself ran");
        assertFalse(covered.contains(new MethodKey(RtBase.class.getName(), "overridden", "()V")),
                "RtBase.overridden never ran, and nothing should invent it");
    }

    /** With traceRTInfo off, the receiver type is simply not recorded - and nothing else changes. */
    @Test
    public void withoutTraceRTInfoOnlyTheDeclaringTypeIsRecorded() throws Exception {
        Set<MethodKey> covered = runRtSub(false).methods();

        assertTrue(covered.contains(new MethodKey(RtBase.class.getName(), "inherited", "()V")));
        assertFalse(covered.contains(new MethodKey(RtSub.class.getName(), "inherited", "()V")),
                "no RT probe was emitted");
    }

    /**
     * Instruments RtBase and RtSub, then calls both an inherited and an overridden method on an
     * RtSub instance.
     */
    private CoverageSnapshot runRtSub(boolean traceRTInfo) throws Exception {
        ClassFilter classFilter = new ClassFilter();
        CoverageTransformer transformer = new CoverageTransformer(classFilter,
                InstrumentationStrategyFactory.create(CoverageLevel.METH, classFilter, traceRTInfo));

        String baseInternal = RtBase.class.getName().replace('.', '/');
        String subInternal = RtSub.class.getName().replace('.', '/');
        byte[] base = transformer.transform(getClass().getClassLoader(), baseInternal, null, null,
                readClassBytes(baseInternal));
        byte[] sub = transformer.transform(getClass().getClassLoader(), subInternal, null, null,
                readClassBytes(subInternal));
        assertNotNull(base);
        assertNotNull(sub);

        Tracer.install(new InMemoryCoverageCollector());
        TestLifecycleBridge.testClassStarted("DummyTest");

        ByteClassLoader loader = new ByteClassLoader(getClass().getClassLoader());
        loader.define(RtBase.class.getName(), base);
        Class<?> transformedSub = loader.define(RtSub.class.getName(), sub);
        Object instance = transformedSub.getDeclaredConstructor().newInstance();
        transformedSub.getMethod("inherited").invoke(instance);
        transformedSub.getMethod("overridden").invoke(instance);

        return TestLifecycleBridge.testClassFinished("DummyTest");
    }

    private CoverageSnapshot runSample(CoverageTransformer transformer) throws Exception {
        byte[] instrumented = transformer.transform(getClass().getClassLoader(), SAMPLE_INTERNAL_NAME, null,
                null, readSampleBytes());
        assertNotNull(instrumented);

        Tracer.install(new InMemoryCoverageCollector());
        TestLifecycleBridge.testClassStarted("DummyTest");

        ByteClassLoader loader = new ByteClassLoader(getClass().getClassLoader());
        Class<?> transformedSample = loader.define(SAMPLE_CLASS_NAME, instrumented);
        Object instance = transformedSample.getDeclaredConstructor().newInstance();
        transformedSample.getMethod("touch").invoke(instance);

        return TestLifecycleBridge.testClassFinished("DummyTest");
    }

    /**
     * Only AccessConsumer is instrumented. Ahe accessed classes stay uninstrumented (resolved via
     * the parent loader), so any coverage of them can only come from the access probes.
     */
    private CoverageSnapshot runAccessConsumer(CoverageTransformer transformer) throws Exception {
        String consumerName = AccessConsumer.class.getName();
        String consumerInternal = consumerName.replace('.', '/');
        byte[] instrumented = transformer.transform(getClass().getClassLoader(), consumerInternal, null, null,
                readClassBytes(consumerInternal));
        assertNotNull(instrumented);

        Tracer.install(new InMemoryCoverageCollector());
        TestLifecycleBridge.testClassStarted("DummyTest");

        ByteClassLoader loader = new ByteClassLoader(getClass().getClassLoader());
        Class<?> consumer = loader.define(consumerName, instrumented);
        Object instance = consumer.getDeclaredConstructor().newInstance();
        AccessService noop = () -> {
        };
        consumer.getMethod("consume", AccessService.class).invoke(instance, noop);

        return TestLifecycleBridge.testClassFinished("DummyTest");
    }

    private byte[] readSampleBytes() throws IOException {
        return readClassBytes(SAMPLE_INTERNAL_NAME);
    }

    private byte[] readClassBytes(String internalName) throws IOException {
        String resource = "/" + internalName + ".class";
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            assertNotNull(in, "fixture class file not found: " + resource);
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            return buffer.toByteArray();
        }
    }

    private static final class ByteClassLoader extends ClassLoader {
        ByteClassLoader(ClassLoader parent) {
            super(parent);
        }

        Class<?> define(String name, byte[] bytes) {
            return defineClass(name, bytes, 0, bytes.length);
        }
    }
}
