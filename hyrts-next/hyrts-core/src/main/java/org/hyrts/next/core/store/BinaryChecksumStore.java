/*
 * Default ChecksumStore: custom streamed binary format (magic + format-version header +
 * ChecksumFunction id), gzip-compressed
 */
package org.hyrts.next.core.store;

import org.hyrts.next.core.checksum.ClassSummary;
import org.hyrts.next.core.checksum.MethodChecksum;
import org.hyrts.next.core.model.MethodKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public class BinaryChecksumStore implements ChecksumStore {

    private static final Logger log = LoggerFactory.getLogger(BinaryChecksumStore.class);
    private static final int MAGIC = 0x48525453; // "HRTS"
    private static final int FORMAT_VERSION = 4;

    private final StateDirectory stateDirectory;

    public BinaryChecksumStore(StateDirectory stateDirectory) {
        this.stateDirectory = stateDirectory;
    }

    @Override
    public Optional<Map<String, ClassSummary>> load() {
        Path source = stateDirectory.checksumSnapshotFile();
        if (!Files.exists(source)) {
            return Optional.empty();
        }
        try (InputStream fis = Files.newInputStream(source);
             GZIPInputStream gzip = new GZIPInputStream(fis);
             DataInputStream in = new DataInputStream(gzip)) {
            if (in.readInt() != MAGIC) {
                log.warn("checksum snapshot at {} has an unrecognized header, treating as no baseline", source);
                return Optional.empty();
            }
            if (in.readInt() != FORMAT_VERSION) {
                log.warn("checksum snapshot at {} has an unsupported format version, treating as no baseline", source);
                return Optional.empty();
            }
            int classCount = in.readInt();
            Map<String, ClassSummary> snapshot = new LinkedHashMap<>();
            for (int i = 0; i < classCount; i++) {
                ClassSummary summary = readClassSummary(in);
                snapshot.put(summary.className(), summary);
            }
            return Optional.of(snapshot);
        } catch (IOException e) {
            log.warn("failed to read checksum snapshot at {}, treating as no baseline", source, e);
            return Optional.empty();
        }
    }

    @Override
    public void save(Map<String, ClassSummary> snapshot) throws IOException {
        stateDirectory.ensureExists();
        writeSnapshot(stateDirectory.checksumSnapshotFile(), snapshot);
    }

    @Override
    public void stagePending(Map<String, ClassSummary> snapshot) throws IOException {
        Path target = stateDirectory.pendingChecksumSnapshotFile();
        Files.createDirectories(target.getParent());
        writeSnapshot(target, snapshot);
    }

    @Override
    public boolean commitPending() throws IOException {
        Path pending = stateDirectory.pendingChecksumSnapshotFile();
        if (!Files.exists(pending)) {
            return false;
        }
        stateDirectory.ensureExists();
        Files.move(pending, stateDirectory.checksumSnapshotFile(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return true;
    }

    @Override
    public void discardPending() throws IOException {
        Files.deleteIfExists(stateDirectory.pendingChecksumSnapshotFile());
    }

    private static void writeSnapshot(Path target, Map<String, ClassSummary> snapshot) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try (OutputStream fos = Files.newOutputStream(tmp);
             GZIPOutputStream gzip = new GZIPOutputStream(fos);
             DataOutputStream out = new DataOutputStream(gzip)) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeInt(snapshot.size());
            for (ClassSummary summary : snapshot.values()) {
                writeClassSummary(out, summary);
            }
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void writeClassSummary(DataOutputStream out, ClassSummary summary) throws IOException {
        out.writeUTF(summary.className());
        out.writeBoolean(summary.superName() != null);
        if (summary.superName() != null) {
            out.writeUTF(summary.superName());
        }
        out.writeInt(summary.interfaces().size());
        for (String iface : summary.interfaces()) {
            out.writeUTF(iface);
        }
        out.writeInt(summary.overridableInstanceMethods().size());
        for (MethodKey method : summary.overridableInstanceMethods()) {
            out.writeUTF(method.name());
            out.writeUTF(method.descriptor());
        }
        out.writeUTF(summary.headerChecksum());
        out.writeUTF(summary.contentHash());
        out.writeInt(summary.methodChecksums().size());
        for (Map.Entry<MethodKey, MethodChecksum> entry : summary.methodChecksums().entrySet()) {
            out.writeUTF(entry.getKey().name());
            out.writeUTF(entry.getKey().descriptor());
            out.writeUTF(entry.getValue().checksumHex());
            out.writeBoolean(entry.getValue().isStatic());
            out.writeBoolean(entry.getValue().isPrivate());
            // Length 0 for every build below CoverageLevel.BLOCK, so a HyRTS snapshot pays 4 bytes
            // per method for the count and nothing else.
            long[] blocks = entry.getValue().blockChecksums();
            out.writeInt(blocks.length);
            for (long block : blocks) {
                out.writeLong(block);
            }
        }
    }

    private static ClassSummary readClassSummary(DataInputStream in) throws IOException {
        String className = in.readUTF();
        String superName = in.readBoolean() ? in.readUTF() : null;
        int interfaceCount = in.readInt();
        List<String> interfaces = new ArrayList<>(interfaceCount);
        for (int i = 0; i < interfaceCount; i++) {
            interfaces.add(in.readUTF());
        }
        int methodCount = in.readInt();
        List<MethodKey> methods = new ArrayList<>(methodCount);
        for (int i = 0; i < methodCount; i++) {
            methods.add(new MethodKey(className, in.readUTF(), in.readUTF()));
        }
        String headerChecksum = in.readUTF();
        String contentHash = in.readUTF();
        int checksumCount = in.readInt();
        Map<MethodKey, MethodChecksum> methodChecksums = new LinkedHashMap<>(checksumCount);
        for (int i = 0; i < checksumCount; i++) {
            MethodKey method = new MethodKey(className, in.readUTF(), in.readUTF());
            String checksumHex = in.readUTF();
            boolean isStatic = in.readBoolean();
            boolean isPrivate = in.readBoolean();
            long[] blocks = new long[in.readInt()];
            for (int b = 0; b < blocks.length; b++) {
                blocks[b] = in.readLong();
            }
            methodChecksums.put(method, new MethodChecksum(checksumHex, isStatic, isPrivate, blocks));
        }
        return new ClassSummary(className, superName, interfaces, methods, headerChecksum, contentHash,
                methodChecksums);
    }
}
