package dev.questionbank.service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import dev.questionbank.api.ApiError;
import static org.junit.jupiter.api.Assertions.*;

class NoteImageStorageTest {
    @TempDir Path directory;

    @Test
    void preservesSvgBytesAndExtension() throws Exception {
        var storage = new NoteImageStorage(directory.toString());
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 10 10\"><circle r=\"4\"/></svg>".getBytes(StandardCharsets.UTF_8);
        String key = storage.uploadSvg(svg);
        assertTrue(key.endsWith(".svg"));
        assertArrayEquals(svg, Files.readAllBytes(storage.resolve(key)));
        assertThrows(IllegalArgumentException.class, () -> storage.resolve("../outside.svg"));
    }

    @Test
    void rejectsNonSvgAndExternalEntitiesWithoutWritingFiles() throws Exception {
        var storage = new NoteImageStorage(directory.toString());
        for (String invalid : new String[] {
                "<html/>", "<svg xmlns=\"http://www.w3.org/2000/svg\">",
                "<!DOCTYPE svg [<!ENTITY xxe SYSTEM 'file:///private'>]><svg xmlns=\"http://www.w3.org/2000/svg\">&xxe;</svg>" }) {
            assertThrows(ApiError.class, () -> storage.uploadSvg(invalid.getBytes(StandardCharsets.UTF_8)));
        }
        try (var files = Files.list(directory)) { assertEquals(0, files.count()); }
    }
}
