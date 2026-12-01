package dev.questionbank.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import tools.jackson.databind.json.JsonMapper;

public final class Json {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private Json() {
    }

    public static String write(Object value) {
        return MAPPER.writeValueAsString(value);
    }

    public static Object read(String value) {
        String json = value == null ? "null" : value.trim();
        if (json.startsWith("{"))
            return MAPPER.readValue(json, Map.class);
        if (json.startsWith("["))
            return MAPPER.readValue(json, List.class);
        return MAPPER.readValue(json, Object.class);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> obj(Object v) {
        return v instanceof Map<?, ?> ? (Map<String, Object>) v : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object v) {
        return v instanceof List<?> ? (List<Object>) v : new ArrayList<>();
    }

    public static String str(Object v) {
        return v == null ? "" : v.toString();
    }

    public static int number(Object v, int fallback) {
        return v instanceof Number n ? n.intValue() : fallback;
    }

    public static Map<String, Object> map(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2)
            m.put((String) pairs[i], pairs[i + 1]);
        return m;
    }

    public static String hash(Object value) {
        return hashBytes(write(sorted(value)).getBytes(StandardCharsets.UTF_8));
    }

    public static String hashBytes(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object sorted(Object value) {
        if (value instanceof Map<?, ?> m) {
            var out = new TreeMap<String, Object>();
            m.forEach((k, v) -> out.put(k.toString(), sorted(v)));
            return out;
        }
        if (value instanceof List<?> l)
            return l.stream().map(Json::sorted).toList();
        return value;
    }
}
