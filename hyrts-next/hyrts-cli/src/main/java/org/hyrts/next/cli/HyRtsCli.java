/*
 * Standalone entry point ('java -jar hyrts-cli.jar <diff|select|inspect> ...') for research
 * debugging without any build tool.
 */
package org.hyrts.next.cli;

import org.hyrts.next.core.checksum.ClassFileParser;
import org.hyrts.next.core.checksum.ClassSummary;
import org.hyrts.next.core.config.HyRtsConfig;
import org.hyrts.next.core.diff.ClassFileSource;
import org.hyrts.next.core.diff.ClassInheritanceGraph;
import org.hyrts.next.core.diff.ClasspathScanner;
import org.hyrts.next.core.diff.HybridLevelTransformer;
import org.hyrts.next.core.diff.LookupChangeComputer;
import org.hyrts.next.core.diff.VersionDiffEngine;
import org.hyrts.next.core.model.ChangeSet;
import org.hyrts.next.core.model.FileChangeType;
import org.hyrts.next.core.model.MethodChangeClassifier;
import org.hyrts.next.core.model.MethodChangeType;
import org.hyrts.next.core.model.MethodKey;
import org.hyrts.next.core.select.SelectionPipeline;
import org.hyrts.next.core.select.SelectionResult;
import org.hyrts.next.core.store.BinaryChecksumStore;
import org.hyrts.next.core.store.StateDirectory;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class HyRtsCli {

    private static final Logger log = LoggerFactory.getLogger(HyRtsCli.class);
    private static final String USAGE =
            "usage: hyrts-cli inspect <class-dir> | diff <old-dir> <new-dir> "
                    + "| select <class-dir> [<extra-test-class-dir>...]";

    public static void main(String[] args) {
        try {
            if (args.length == 2 && args[0].equals("inspect")) {
                inspect(Paths.get(args[1]));
            } else if (args.length == 3 && args[0].equals("diff")) {
                diff(Paths.get(args[1]), Paths.get(args[2]));
            } else if (args.length >= 2 && args[0].equals("select")) {
                List<Path> extraRoots = new ArrayList<>();
                for (int i = 2; i < args.length; i++) {
                    extraRoots.add(Paths.get(args[i]));
                }
                select(Paths.get(args[1]), extraRoots);
            } else {
                log.error(USAGE);
                System.exit(1);
            }
        } catch (Exception e) {
            log.error("failed", e);
            System.exit(2);
        }
    }

    private static void inspect(Path root) throws Exception {
        List<ClassFileSource> classes = new ClasspathScanner().scan(root);
        List<ClassSummary> summaries = new ArrayList<>();
        ClassFileParser parser = new ClassFileParser();
        for (ClassFileSource source : classes) {
            logClass(source);
            summaries.add(parser.parse(source.bytes()));
        }
        log.info("scanned {} classes under {}", classes.size(), root);

        ClassInheritanceGraph graph = new ClassInheritanceGraph(summaries);
        for (ClassSummary summary : summaries) {
            log.info("inheritance {} : superName={} interfaces={} subtypes={}",
                    summary.className(), summary.superName(), summary.interfaces(),
                    graph.directSubtypesOf(summary.className()));
            for (MethodKey method : summary.overridableInstanceMethods()) {
                List<String> lcCandidates = new ArrayList<>();
                for (String subtype : graph.allSubtypesOf(summary.className())) {
                    if (graph.inheritsWithoutOverride(subtype, method)) {
                        lcCandidates.add(subtype);
                    }
                }
                log.info("  lookup {} -> LC candidates if added/deleted: {}", method, lcCandidates);
            }
        }
    }

    private static void diff(Path oldRoot, Path newRoot) throws Exception {
        ClassFileParser parser = new ClassFileParser();
        Map<String, ClassSummary> oldSnapshot = new LinkedHashMap<>();
        for (ClassFileSource source : new ClasspathScanner().scan(oldRoot)) {
            ClassSummary summary = parser.parse(source.bytes());
            oldSnapshot.put(summary.className(), summary);
        }

        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(newRoot).build();
        VersionDiffEngine engine = new VersionDiffEngine(new ClasspathScanner(), parser,
                new MethodChangeClassifier(), new LookupChangeComputer(),
                new HybridLevelTransformer(), config);
        VersionDiffEngine.Result result = engine.diff(oldSnapshot, newRoot);

        log.info("diff {} -> {} : {}", oldRoot, newRoot, result.changeSet().summary());
        logChangeSet(result.changeSet());
    }

    private static void select(Path classDir, List<Path> extraRoots) throws Exception {
        Path buildOutputDir = classDir.getParent();
        Path stateDir = buildOutputDir.resolve(".hyrts");
        HyRtsConfig config = HyRtsConfig.builder().stateDirectory(stateDir).build();
        StateDirectory stateDirectory = new StateDirectory(config.stateDirectory());

        List<Path> diffRoots = new ArrayList<>();
        diffRoots.add(classDir);
        diffRoots.add(buildOutputDir.resolve("test-classes"));
        diffRoots.addAll(extraRoots);
        SelectionPipeline.Outcome outcome =
                SelectionPipeline.run(config, diffRoots, Collections.emptyList(), null);
        SelectionResult selectionResult = outcome.selection();

        log.info("select {} (baseline: {}) : {}", diffRoots,
                outcome.firstRun() ? "none, first run" : stateDirectory.checksumSnapshotFile(),
                outcome.changeSet().summary());
        logChangeSet(outcome.changeSet());
        log.info("selection ({}) : {}", outcome.strategyName(), selectionResult.summary());
        log.info("  selected : {}", selectionResult.selectedTests());
        log.info("  excluded : {}", selectionResult.excludedTests());
        log.info("  new      : {}", selectionResult.newTests());

        new BinaryChecksumStore(stateDirectory).save(outcome.newSnapshot());
        log.info("committed new baseline ({} classes) to {}", outcome.newSnapshot().size(),
                stateDirectory.checksumSnapshotFile());
    }

    private static void logChangeSet(ChangeSet changes) {
        for (FileChangeType type : FileChangeType.values()) {
            if (!changes.fileChanges(type).isEmpty()) {
                log.info("  {} : {}", type.mnemonic(), changes.fileChanges(type));
            }
        }
        for (MethodChangeType type : MethodChangeType.values()) {
            if (!changes.methodChanges(type).isEmpty()) {
                log.info("  {} : {}", type, changes.methodChanges(type));
            }
        }
        for (ChangeSet.LcEntry entry : changes.lookupChanges()) {
            log.info("  LC : {}", entry);
        }
    }

    private static void logClass(ClassFileSource source) throws Exception {
        ClassReader reader = new ClassReader(source.bytes());
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(int version, int access, String name, String signature,
                               String superName, String[] interfaces) {
                log.info("class {}", name.replace('/', '.'));
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                              String signature, String[] exceptions) {
                log.info("  method {}{}", name, descriptor);
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }
}
