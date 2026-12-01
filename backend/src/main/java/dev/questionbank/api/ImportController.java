package dev.questionbank.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.questionbank.service.QuestionImportService;

@RestController
@RequestMapping("/api/v1/imports")
public class ImportController {
    private final QuestionImportService imports;

    public ImportController(QuestionImportService imports) {
        this.imports = imports;
    }

    @GetMapping
    public Map<String, Object> history(@RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int pageSize) {
        return imports.history(page, pageSize);
    }

    @PostMapping("/preview")
    public ResponseEntity<?> preview(@RequestBody Map<String, Object> document) {
        return ResponseEntity.status(201).body(imports.preview(document));
    }

    @GetMapping("/{id}")
    public Map<String, Object> details(@PathVariable String id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "100") int pageSize) {
        return imports.details(id, page, pageSize);
    }

    @PostMapping("/{id}/commit")
    public Map<String, Object> commit(@PathVariable String id,
            @RequestParam(defaultValue = "false") boolean includeInvalid) {
        return imports.commit(id, includeInvalid);
    }

    @GetMapping("/{id}/items/{itemId}")
    public Map<String, Object> item(@PathVariable String id, @PathVariable String itemId) {
        return imports.item(id, itemId);
    }

    @PutMapping("/{id}/items/{itemId}")
    public Map<String, Object> repair(@PathVariable String id, @PathVariable String itemId,
            @RequestBody Map<String, Object> document) {
        return imports.repair(id, itemId, document);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable String id) {
        return imports.delete(id);
    }

    @GetMapping("/{id}/errors.csv")
    public ResponseEntity<byte[]> errors(@PathVariable String id) {
        byte[] content = imports.errorCsv(id).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"import-batch-" + id + "-errors.csv\"")
                .body(content);
    }

    @GetMapping("/schema")
    public ResponseEntity<byte[]> schema() throws IOException {
        return download("import/question-import.schema.json", "question-import.schema.json");
    }

    @GetMapping("/template")
    public ResponseEntity<byte[]> template() throws IOException {
        return download("import/question-import.template.json", "question-import.template.json");
    }

    @GetMapping("/sample")
    public ResponseEntity<byte[]> sample() throws IOException {
        return download("import/question-import.sample.json", "question-import.sample.json");
    }

    private ResponseEntity<byte[]> download(String resourcePath, String fileName) throws IOException {
        byte[] content = new ClassPathResource(resourcePath).getContentAsByteArray();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .body(content);
    }
}
