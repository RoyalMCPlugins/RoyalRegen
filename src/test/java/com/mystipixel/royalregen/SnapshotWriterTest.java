package com.mystipixel.royalregen;

import com.mystipixel.royalregen.util.SnapshotWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapshotWriterTest {

    @TempDir
    Path dir;

    private SnapshotWriter<List<String>> writer(File file) {
        return new SnapshotWriter<>(file, Logger.getAnonymousLogger(), lines -> String.join("\n", lines));
    }

    @Test
    void closeWritesTheFinalStateSynchronously() throws Exception {
        File file = dir.resolve("data.yml").toFile();
        writer(file).close(List.of("farm", "mine"));
        assertEquals("farm\nmine", Files.readString(file.toPath()));
    }

    @Test
    void anUnchangedSnapshotIsNotWrittenAgain() throws Exception {
        File file = dir.resolve("data.yml").toFile();
        SnapshotWriter<List<String>> writer = writer(file);
        writer.submit(List.of("farm"));
        long deadline = System.currentTimeMillis() + 10_000;
        while (!file.exists() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertTrue(file.exists());
        Files.delete(file.toPath());
        writer.close(List.of("farm"));      // equal, so the deleted file stays gone
        assertFalse(file.exists());
    }
}
