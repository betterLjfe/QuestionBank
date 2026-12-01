package dev.questionbank.api;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import dev.questionbank.persistence.Store;
import dev.questionbank.support.Json;
import static dev.questionbank.support.Json.map;

@RestController
@RequestMapping("/api/v1/media")
public class MediaController {
    private final Store store;
    private final Path storage;

    public MediaController(Store store, @Value("${app.storage}") String storage) {
        this.store = store;
        this.storage = Path.of(storage).toAbsolutePath().normalize();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> upload(@RequestPart("file") MultipartFile file) throws Exception {
        if (file.isEmpty() || file.getSize() > 10 * 1024 * 1024)
            throw new ApiError(422, "Ảnh phải có kích thước từ 1 byte đến 10 MB.");
        String mime = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        if (!mime.startsWith("image/"))
            throw new ApiError(415, "Chỉ nhận tệp hình ảnh.");
        byte[] bytes = file.getBytes();
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        if (image == null)
            throw new ApiError(422, "Tệp không phải ảnh hợp lệ.");
        String id = UUID.randomUUID().toString(), key = id + extension(mime);
        Files.createDirectories(storage);
        Files.write(storage.resolve(key), bytes);
        store.insert("media_assets",
                map("id", id, "replaces_id", null, "display_name", safeName(file.getOriginalFilename()), "storage_key",
                        key, "sha256", Json.hashBytes(bytes), "detected_mime", mime, "byte_size", bytes.length, "width",
                        image.getWidth(), "height", image.getHeight(), "created_at", Instant.now().toString()));
        store.audit("UPLOAD", "media", id, map("displayName", file.getOriginalFilename()));
        return ResponseEntity.status(201).body(store.get("media_assets", id));
    }

    @GetMapping("/{id}/content")
    public ResponseEntity<?> content(@PathVariable String id) throws Exception {
        var media = store.get("media_assets", id);
        Path file = storage.resolve((String) media.get("storageKey")).normalize();
        if (!file.startsWith(storage) || !Files.isRegularFile(file))
            throw new ApiError(404, "Không tìm thấy tệp ảnh.");
        return ResponseEntity.ok().contentType(MediaType.parseMediaType((String) media.get("detectedMime")))
                .body(new ByteArrayResource(Files.readAllBytes(file)));
    }

    private String safeName(String name) {
        return name == null || name.isBlank() ? "image" : name.replaceAll("[^a-zA-Z0-9._ -]", "_");
    }

    private String extension(String mime) {
        return switch (mime) {
            case "image/png" -> ".png";
            case "image/jpeg" -> ".jpg";
            case "image/gif" -> ".gif";
            case "image/webp" -> ".webp";
            default -> ".img";
        };
    }
}
