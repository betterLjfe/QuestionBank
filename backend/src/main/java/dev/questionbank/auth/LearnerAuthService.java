package dev.questionbank.auth;

import dev.questionbank.api.ApiError;
import dev.questionbank.persistence.Store;
import static dev.questionbank.support.Json.*;
import java.time.Instant;
import java.util.*;
import java.security.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DuplicateKeyException;

@Service
public class LearnerAuthService {
    private final Store store;
    private final SecureRandom random = new SecureRandom();

    public LearnerAuthService(Store store) {
        this.store = store;
    }

    @Transactional
    public Map<String, Object> authenticate(Map<String, Object> body, boolean register) {
        String username = str(body.get("username")).trim().toLowerCase(Locale.ROOT);
        String password = str(body.get("password"));
        if (!username.matches("[a-z0-9_.@-]{3,80}") || password.length() < 10 || password.length() > 256)
            throw new ApiError(422, "Username: 3–80 characters; password: 10–256 characters.");
        String id;
        if (register) {
            id = UUID.randomUUID().toString();
            byte[] salt = new byte[16];
            random.nextBytes(salt);
            try {
                store.insert("learner_users", map("id", id, "username", username,
                        "password_hash", HexFormat.of().formatHex(salt) + ":" + derive(password, salt), "created_at",
                        Instant.now().toString()));
            } catch (DuplicateKeyException e) {
                throw new ApiError(409, "Username already exists.");
            }
        } else {
            var users = store.rows("SELECT * FROM learner_users WHERE username=?", username);
            String encoded = users.isEmpty() ? "00000000000000000000000000000000:" + "0".repeat(64)
                    : str(users.getFirst().get("passwordHash"));
            String[] parts = encoded.split(":");
            boolean valid = MessageDigest.isEqual(HexFormat.of().parseHex(parts[1]),
                    HexFormat.of().parseHex(derive(password, HexFormat.of().parseHex(parts[0]))));
            if (!valid || users.isEmpty())
                throw new ApiError(401, "Invalid username or password.");
            id = str(users.getFirst().get("id"));
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        store.insert("learner_tokens",
                map("id", hash(token), "user_id", id, "expires_at", Instant.now().plusSeconds(604800).toString()));
        return map("token", token, "username", username);
    }

    public String user(String authorization) {
        String token = AuthController.token(authorization);
        var rows = store.rows("SELECT user_id FROM learner_tokens WHERE id=? AND expires_at>?", hash(token),
                Instant.now().toString());
        if (token == null || rows.isEmpty())
            throw new ApiError(401, "Please sign in to your learner account.");
        return str(rows.getFirst().get("userId"));
    }

    public void logout(String authorization) {
        store.delete("learner_tokens", hash(AuthController.token(authorization)));
    }

    private String derive(String password, byte[] salt) {
        var spec = new PBEKeySpec(password.toCharArray(), salt, 210000, 256);
        try {
            return HexFormat.of()
                    .formatHex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            spec.clearPassword();
        }
    }
}
