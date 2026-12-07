package dev.questionbank.api;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import dev.questionbank.auth.LearnerAuthService;
import dev.questionbank.persistence.Store;
import static dev.questionbank.support.Json.map;
import static dev.questionbank.support.Json.str;

@RestController
@RequestMapping("/api/v1/learning")
public class QuestionNoteController {
    private final Store store;
    private final LearnerAuthService auth;
    private final JdbcTemplate jdbc;
    private final dev.questionbank.service.NoteImageStorage images;

    public QuestionNoteController(Store store, LearnerAuthService auth, JdbcTemplate jdbc, dev.questionbank.service.NoteImageStorage images) {
        this.store = store;
        this.auth = auth;
        this.jdbc = jdbc;
        this.images = images;
    }

    private String allowed(String token, String session, String question) {
        String user = auth.user(token);
        if (store.count(
                "SELECT COUNT(*) FROM practice_sessions s JOIN answer_history h ON h.session_id=s.id AND h.user_id=s.user_id WHERE s.id=? AND s.user_id=? AND (s.mode IN ('PRACTICE','REVIEW') OR s.status='COMPLETED') AND h.question_id=?",
                session, user, question) == 0)
            throw new ApiError(403, "Chỉ xem và sửa ghi chú sau khi trả lời câu hỏi luyện tập hoặc đã nộp bài thi thử.");
        return user;
    }

    private Map<String, Object> note(String user, String question) {
        var rows = store.rows("SELECT id,note_text,lock_version FROM question_notes WHERE user_id=? AND question_id=?",
                user, question);
        if (rows.isEmpty())
            return map("noteText", "", "lockVersion", 0, "images", List.of());
        var result = rows.getFirst();
        result.put("images",
                store.rows("SELECT id FROM question_note_images WHERE note_id=? ORDER BY id", result.get("id")));
        return result;
    }

    @GetMapping("/sessions/{session}/questions/{question}/note")
    public Object get(@RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable String session, @PathVariable String question) {
        return note(allowed(token, session, question), question);
    }

    @PutMapping(value = "/sessions/{session}/questions/{question}/note", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional(rollbackFor = Exception.class)
    public Object save(@RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable String session, @PathVariable String question,
            @RequestParam(defaultValue = "") String text, @RequestParam long version,
            @RequestParam(required = false) List<String> keep, @RequestPart(required = false) List<MultipartFile> files)
            throws IOException {
        String user = allowed(token, session, question);
        store.rows("SELECT id FROM learner_users WHERE id=? FOR UPDATE", user);
        var current = note(user, question);
        if (((Number) current.get("lockVersion")).longValue() != version)
            throw new ApiError(409, "Ghi chú đã thay đổi ở tab khác. Hãy tải lại trước khi sửa.");
        var retained = new HashSet<>(keep == null ? List.<String>of() : keep);
        var uploads = files == null ? List.<MultipartFile>of() : files;
        if (text.length() > 20000 || retained.size() + uploads.size() > 5)
            throw new ApiError(422, "Tối đa 20.000 ký tự và 5 ảnh mỗi ghi chú.");
        String id = current.containsKey("id") ? str(current.get("id")) : UUID.randomUUID().toString();
        var existing = store.rows("SELECT id,file_path FROM question_note_images WHERE note_id=?", id);
        if (!existing.stream().map(x -> str(x.get("id"))).toList().containsAll(retained))
            throw new ApiError(422, "Ảnh không thuộc ghi chú này.");
        if (!current.containsKey("id"))
            store.insert("question_notes", map("id", id, "user_id", user, "question_id", question, "note_text", ""));
        store.executeUpdate("UPDATE question_notes SET note_text=?,lock_version=lock_version+1 WHERE id=?", text, id);
        for (var old : existing)
            if (!retained.contains(str(old.get("id")))) {
                store.delete("question_note_images", str(old.get("id")));
                images.deleteAfterCommit(str(old.get("filePath")));
            }
        for (var file : uploads) {
            if (file.isEmpty() || file.getSize() > 5 * 1024 * 1024)
                throw new ApiError(422, "Mỗi ảnh phải nhỏ hơn hoặc bằng 5 MB.");
            if ("image/svg+xml".equalsIgnoreCase(file.getContentType())) {
                store.insert("question_note_images",
                        map("id", UUID.randomUUID().toString(), "note_id", id, "file_path", images.uploadSvg(file.getBytes())));
                continue;
            }
            try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(file.getBytes()))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext())
                    throw new ApiError(422, "Chỉ nhận ảnh PNG, JPEG, GIF hoặc SVG hợp lệ.");
                var reader = readers.next();
                try {
                    reader.setInput(input);
                    if (!Set.of("png", "jpeg", "jpg", "gif").contains(reader.getFormatName().toLowerCase(Locale.ROOT))
                            || (long) reader.getWidth(0) * reader.getHeight(0) > 16000000)
                        throw new ApiError(422, "Ảnh không hợp lệ hoặc vượt 16 triệu pixel.");
                    var output = new ByteArrayOutputStream();
                    ImageIO.write(reader.read(0), "png", output);
                    store.insert("question_note_images",
                            map("id", UUID.randomUUID().toString(), "note_id", id, "file_path", images.upload(output.toByteArray())));
                } finally {
                    reader.dispose();
                }
            }
        }
        return note(user, question);
    }

    @GetMapping("/note-images/{id}/content")
    public ResponseEntity<org.springframework.core.io.Resource> image(@RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable String id) {
        String user = auth.user(token);
        var bytes = jdbc.query(
                "SELECT i.file_path FROM question_note_images i JOIN question_notes n ON n.id=i.note_id WHERE i.id=? AND n.user_id=?",
                (rs, n) -> rs.getString(1), id, user);
        if (bytes.isEmpty())
            throw new ApiError(404, "Không tìm thấy ảnh.");
        var resource = new org.springframework.core.io.FileSystemResource(images.resolve(bytes.getFirst()));
        if (!resource.isReadable()) throw new ApiError(404, "Image file not found.");
        var mime = bytes.getFirst().endsWith(".svg") ? MediaType.parseMediaType("image/svg+xml") : MediaType.IMAGE_PNG;
        return ResponseEntity.ok().contentType(mime).cacheControl(CacheControl.noStore())
                .header("Content-Security-Policy", "sandbox; default-src 'none'; style-src 'unsafe-inline'")
                .header("X-Content-Type-Options", "nosniff").body(resource);
    }
}
