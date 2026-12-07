package dev.questionbank.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class NoteImageStorage {
    private final Path root;

    public NoteImageStorage(@Value("${app.note-image-storage:./data/note-images}") String directory) {
        root = Path.of(directory).toAbsolutePath().normalize();
    }

    public Path resolve(String key) {
        if (key == null || !key.matches("[a-zA-Z0-9-]+\\.(png|svg)"))
            throw new IllegalArgumentException("Invalid note image path");
        return root.resolve(key);
    }

    // A complete file is moved into place before its path is stored in the database.
    public String write(String id, byte[] bytes) throws IOException {
        return write(id, bytes, ".png");
    }

    private String write(String id, byte[] bytes, String extension) throws IOException {
        String key = id + extension;
        Path destination = resolve(key);
        Files.createDirectories(root);
        Path temporary = Files.createTempFile(root, "upload-", ".tmp");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
        return key;
    }

    public String upload(byte[] bytes) throws IOException {
        return upload(bytes, ".png");
    }

    public String uploadSvg(byte[] bytes) throws IOException {
        try {
            var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var root = factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(bytes)).getDocumentElement();
            if (!"svg".equals(root.getLocalName()) || !"http://www.w3.org/2000/svg".equals(root.getNamespaceURI()))
                throw new IllegalArgumentException("Invalid SVG root");
        } catch (Exception ex) {
            throw new dev.questionbank.api.ApiError(422, "Tệp SVG không hợp lệ.");
        }
        return upload(bytes, ".svg");
    }

    private String upload(byte[] bytes, String extension) throws IOException {
        String key = write(UUID.randomUUID().toString(), bytes, extension);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) deleteQuietly(key);
                }
            });
        }
        return key;
    }

    public void deleteAfterCommit(String key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            deleteQuietly(key);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { deleteQuietly(key); }
        });
    }

    private void deleteQuietly(String key) {
        try { Files.deleteIfExists(resolve(key)); }
        catch (IOException ex) {
            org.slf4j.LoggerFactory.getLogger(NoteImageStorage.class).warn("Could not delete note image {}", key, ex);
        }
    }
}
