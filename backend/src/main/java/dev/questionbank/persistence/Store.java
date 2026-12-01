package dev.questionbank.persistence;

import java.sql.Clob;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import dev.questionbank.api.ApiError;
import static dev.questionbank.support.Json.map;
import static dev.questionbank.support.Json.read;
import static dev.questionbank.support.Json.str;
import static dev.questionbank.support.Json.write;

@Repository
public class Store {
    public final JdbcTemplate jdbc;

    public Store(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Map<String, Object>> rows(String sql, Object... args) {
        return jdbc.query(sql, (rs, n) -> row(rs), args);
    }

    public Map<String, Object> get(String table, String id) {
        var rows = rows("SELECT * FROM " + table + " WHERE id=?", id);
        if (rows.isEmpty())
            throw new ApiError(404, "Không tìm thấy dữ liệu.");
        return rows.getFirst();
    }

    public long count(String sql, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, args));
    }

    public void insert(String table, Map<String, Object> values) {
        jdbc.update("INSERT INTO " + table + " (" + String.join(",", values.keySet()) + ") VALUES ("
                + String.join(",", Collections.nCopies(values.size(), "?")) + ")", values.values().toArray());
    }

    public void update(String table, String id, Map<String, Object> values) {
        var args = new ArrayList<>(values.values());
        args.add(id);
        jdbc.update("UPDATE " + table + " SET " + String.join(",", values.keySet().stream().map(k -> k + "=?").toList())
                + " WHERE id=?", args.toArray());
    }

    public void delete(String table, String id) {
        jdbc.update("DELETE FROM " + table + " WHERE id=?", id);
    }

    public int executeUpdate(String sql, Object... args) {
        return jdbc.update(sql, args);
    }

    public boolean updateLocked(String table, String id, long lockVersion, Map<String, Object> values) {
        var assignments = new ArrayList<>(values.keySet().stream().map(k -> k + "=?").toList());
        assignments.add("lock_version=lock_version+1");
        var args = new ArrayList<>(values.values());
        args.add(id);
        args.add(lockVersion);
        return jdbc.update("UPDATE " + table + " SET " + String.join(",", assignments)
                + " WHERE id=? AND lock_version=?", args.toArray()) == 1;
    }

    public void audit(String action, String entity, String id, Object details) {
        insert("audit_logs",
                map("id", UUID.randomUUID().toString(), "actor", "local-admin", "action", action, "entity_type", entity,
                        "entity_id", id, "details_json", write(details), "correlation_id", UUID.randomUUID().toString(),
                        "created_at", java.time.Instant.now().toString()));
    }

    private Map<String, Object> row(ResultSet rs) throws SQLException {
        var m = new LinkedHashMap<String, Object>();
        var meta = rs.getMetaData();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            String key = meta.getColumnLabel(i).toLowerCase(Locale.ROOT);
            Object value = rs.getObject(i);
            if (value instanceof Clob)
                value = rs.getString(i);
            if (key.endsWith("_json")) {
                key = key.substring(0, key.length() - 5);
                value = read(str(value));
            }
            m.put(apiField(key), value);
        }
        return m;
    }

    /** Database snake_case is returned to API clients as camelCase. */
    public static String apiField(String databaseColumn) {
        StringBuilder name = new StringBuilder();
        boolean upper = false;
        for (char c : databaseColumn.toCharArray()) {
            if (c == '_')
                upper = true;
            else {
                name.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return name.toString();
    }
}
