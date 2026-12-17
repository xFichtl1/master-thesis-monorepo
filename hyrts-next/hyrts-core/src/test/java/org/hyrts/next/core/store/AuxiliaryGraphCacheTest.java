package org.hyrts.next.core.store;

import org.hyrts.next.core.checksum.ClassSummary;
import org.hyrts.next.core.model.MethodKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuxiliaryGraphCacheTest {

    private static Map<String, ClassSummary> skeletons() {
        Map<String, ClassSummary> map = new LinkedHashMap<>();
        map.put("com.example.Base", new ClassSummary("com.example.Base", "java.lang.Object",
                Arrays.asList("com.example.Marker"),
                Arrays.asList(new MethodKey("com.example.Base", "run", "()V")),
                "h", "c", Collections.emptyMap()));
        map.put("com.example.Sub", new ClassSummary("com.example.Sub", "com.example.Base",
                Collections.emptyList(), Collections.emptyList(),
                "h", "c", Collections.emptyMap()));
        return map;
    }

    private static Path jarWith(Path dir, String name, byte[] bytes) throws IOException {
        Path jar = dir.resolve(name);
        Files.write(jar, bytes);
        return jar;
    }

    @Test
    void roundTripsSkeletonsForAnUnchangedJar(@TempDir Path dir) throws IOException {
        AuxiliaryGraphCache cache = new AuxiliaryGraphCache(new StateDirectory(dir.resolve("state")));
        Path jar = jarWith(dir, "dep.jar", "original".getBytes(StandardCharsets.UTF_8));

        cache.put(jar, skeletons());
        Optional<Map<String, ClassSummary>> loaded = cache.get(jar);

        assertTrue(loaded.isPresent());
        Map<String, ClassSummary> map = loaded.get();
        assertEquals(2, map.size());
        ClassSummary base = map.get("com.example.Base");
        assertEquals("java.lang.Object", base.superName());
        assertEquals(Arrays.asList("com.example.Marker"), base.interfaces());
        assertEquals(1, base.overridableInstanceMethods().size());
        assertEquals("run", base.overridableInstanceMethods().get(0).name());
        assertEquals("com.example.Base", base.overridableInstanceMethods().get(0).ownerClassName());
        assertEquals("com.example.Base", map.get("com.example.Sub").superName());
    }

    @Test
    void missesWhenTheJarSizeChanges(@TempDir Path dir) throws IOException {
        AuxiliaryGraphCache cache = new AuxiliaryGraphCache(new StateDirectory(dir.resolve("state")));
        Path jar = jarWith(dir, "dep.jar", "original".getBytes(StandardCharsets.UTF_8));
        cache.put(jar, skeletons());

        Files.write(jar, "a much longer set of bytes".getBytes(StandardCharsets.UTF_8));

        assertFalse(cache.get(jar).isPresent());
    }

    @Test
    void missesWhenTheJarModificationTimeChanges(@TempDir Path dir) throws IOException {
        AuxiliaryGraphCache cache = new AuxiliaryGraphCache(new StateDirectory(dir.resolve("state")));
        Path jar = jarWith(dir, "dep.jar", "original".getBytes(StandardCharsets.UTF_8));
        cache.put(jar, skeletons());

        // Same bytes (same size), later timestamp: a rebuild that reproduced identical content.
        Files.setLastModifiedTime(jar,
                FileTime.fromMillis(Files.getLastModifiedTime(jar).toMillis() + 5000));

        assertFalse(cache.get(jar).isPresent());
    }

    @Test
    void missesWhenNoCacheFileExists(@TempDir Path dir) throws IOException {
        AuxiliaryGraphCache cache = new AuxiliaryGraphCache(new StateDirectory(dir.resolve("state")));
        Path jar = jarWith(dir, "dep.jar", "original".getBytes(StandardCharsets.UTF_8));

        assertFalse(cache.get(jar).isPresent());
    }
}
