package dev.questionbank.service;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import static dev.questionbank.support.Json.map;

/**
 * Curated choices shown to the local administrator when a certification is
 * created.
 */
@Component
public class CertificationCatalog {
    private final List<Map<String, Object>> items = List.of(
            map("provider", "Microsoft", "code", "AZ-900", "name", "Microsoft Azure Fundamentals"),
            map("provider", "Microsoft", "code", "AZ-104", "name", "Microsoft Azure Administrator"),
            map("provider", "Microsoft", "code", "AZ-305", "name", "Microsoft Azure Solutions Architect Expert"),
            map("provider", "AWS", "code", "CLF-C02", "name", "AWS Certified Cloud Practitioner"),
            map("provider", "AWS", "code", "SAA-C03", "name", "AWS Certified Solutions Architect – Associate"),
            map("provider", "Google Cloud", "code", "PCA", "name", "Professional Cloud Architect"),
            map("provider", "Cisco", "code", "200-301", "name", "CCNA"));

    public List<Map<String, Object>> items() {
        return items;
    }

    public boolean contains(String provider, String code, String name) {
        return items.stream().anyMatch(
                x -> provider.equals(x.get("provider")) && code.equals(x.get("code")) && name.equals(x.get("name")));
    }
}
