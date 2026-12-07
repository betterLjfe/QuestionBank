package dev.questionbank.support;

import java.util.Locale;
import java.util.Map;

import org.springframework.context.i18n.LocaleContextHolder;

import tools.jackson.databind.json.JsonMapper;

/** Uses the same UTF-8 catalogs imported by the frontend. */
public final class Messages {
    private static final Map<String, String> VI = load("vi");
    private static final Map<String, String> EN = load("en");

    private Messages() {
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> load(String language) {
        try (var input = Messages.class.getResourceAsStream("/i18n/" + language + ".json")) {
            return new JsonMapper().readValue(input, Map.class);
        } catch (Exception error) {
            throw new IllegalStateException("Cannot load language catalog", error);
        }
    }

    public static String text(String key) {
        Locale locale = LocaleContextHolder.getLocale();
        return ("en".equals(locale.getLanguage()) ? EN : VI).get(key);
    }
}
