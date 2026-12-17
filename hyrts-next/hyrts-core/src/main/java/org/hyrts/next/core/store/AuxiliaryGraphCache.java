/*
 * Per-jar, cross-build cache of the inheritance SKELETON of dependency jars on the test classpath,
 * so VersionDiffEngine.scanAuxiliary() does not re-read and re-ASM-parse every dependency jar on
 * every `select` when the jars have not changed.
 */
package org.hyrts.next.core.store;

import org.hyrts.next.core.checksum.ClassSummary;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public class AuxiliaryGraphCache {

    private static final Logger log = LoggerFactory.getLogger(AuxiliaryGraphCache.class);
    private static final int MAGIC = 0x48415558; // "HAUX"
    private static final int FORMAT_VERSION = 1;

    private final StateDirectory stateDirectory;

    public AuxiliaryGraphCache(StateDirectory stateDirectory) {
        this.stateDirectory = stateDirectory;
    }

    public Optional<Map<String, ClassSummary>> get(Path jar) {
        Path cacheFile = cacheFileFor(jar);
        if (cacheFile == null || !Files.exists(cacheFile)) {
            return Optional.empty();
        }
        try {
            String path = jar.toAbsolutePath().normalize().toString();
            long size = Files.size(jar);
            long mtime = Files.getLastModifiedTime(jar).toMillis();
            try (InputStream fis = Files.newInputStream(cacheFile);
                 GZIPInputStream gzip = new GZIPInputStream(fis);
                 DataInputStream in = new DataInputStream(gzip)) {
                if (in.readInt() != MAGIC || in.readInt() != FORMAT_VERSION) {
                    return Optional.empty();
                }
                if (!in.readUTF().equals(path) || in.readLong() != size || in.readLong() != mtime) {
                    return Optional.empty(); // jar changed (or a hash collision on the filename)
                }
                int classCount = in.readInt();
                Map<String, ClassSummary> result = new LinkedHashMap<>(classCount);
                for (int i = 0; i < classCount; i++) {
                    ClassSummary summary = readSkeleton(in);
                    result.put(summary.className(), summary);
                }
                return Optional.of(result);
            }
        } catch (IOException e) {
            log.debug("aux cache read miss for {}, will rescan", jar, e);
            return Optional.empty();
        }
    }

    public void put(Path jar, Map<String, ClassSummary> skeletons) {
        Path cacheFile = cacheFileFor(jar);
        if (cacheFile == null) {
            return;
        }
        try {
            Files.createDirectories(cacheFile.getParent());
            String path = jar.toAbsolutePath().normalize().toString();
            long size = Files.size(jar);
            long mtime = Files.getLastModifiedTime(jar).toMillis();
            Path tmp = cacheFile.resolveSibling(cacheFile.getFileName() + ".tmp");
            try (OutputStream fos = Files.newOutputStream(tmp);
                 GZIPOutputStream gzip = new GZIPOutputStream(fos);
                 DataOutputStream out = new DataOutputStream(gzip)) {
                out.writeInt(MAGIC);
                out.writeInt(FORMAT_VERSION);
                out.writeUTF(path);
                out.writeLong(size);
                out.writeLong(mtime);
                out.writeInt(skeletons.size());
                for (ClassSummary summary : skeletons.values()) {
                    writeSkeleton(out, summary);
                }
            }
            Files.move(tmp, cacheFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.debug("aux cache write failed for {}, leaving it uncached", jar, e);
        }
    }

    private Path cacheFileFor(Path jar) {
        String path = jar.toAbsolutePath().normalize().toString();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(path.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder(32);
            for (int i = 0; i < 16; i++) { // 16 bytes is enough for a filename
                name.append(Character.forDigit((hash[i] >> 4) & 0xf, 16));
                name.append(Character.forDigit(hash[i] & 0xf, 16));
            }
            return stateDirectory.auxCacheDir().resolve(name.append(".aux").toString());
        } catch (NoSuchAlgorithmException e) {
            return null; // unreachable, SHA256 should be included in every JVM build
        }
    }

    private static void writeSkeleton(DataOutputStream out, ClassSummary summary) throws IOException {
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
    }

    private static ClassSummary readSkeleton(DataInputStream in) throws IOException {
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
        // an auxiliary class exists only to widen the inheritance graph, which
        // never reads header/content/method checksums
        return new ClassSummary(className, superName, interfaces, methods, "", "",
                Collections.<MethodKey, org.hyrts.next.core.checksum.MethodChecksum>emptyMap());
    }
}
