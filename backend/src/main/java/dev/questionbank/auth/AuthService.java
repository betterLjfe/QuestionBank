package dev.questionbank.auth;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class AuthService {
    private final String username;
    private final String password;
    private final Set<String> sessions = ConcurrentHashMap.newKeySet();

    public AuthService(@Value("${app.admin.username:admin}") String username,
            @Value("${app.admin.password:abmin}") String password) {
        this.username = username;
        this.password = password;
    }

    public String login(String candidateUsername, String candidatePassword) {
        if (!username.equals(candidateUsername) || !password.equals(candidatePassword))
            return null;
        String token = UUID.randomUUID().toString();
        sessions.add(token);
        return token;
    }

    public boolean isValid(String token) {
        return token != null && sessions.contains(token);
    }

    public void logout(String token) {
        if (token != null)
            sessions.remove(token);
    }
}
