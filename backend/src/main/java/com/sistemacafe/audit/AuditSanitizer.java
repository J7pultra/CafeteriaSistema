package com.sistemacafe.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.stereotype.Component;

import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Sanitiza payloads y mensajes antes de persistirlos en auditoría para evitar fuga de secretos o JWT.
 */
@Component
public class AuditSanitizer {

    private static final String REDACTED = "[REDACTED]";
    private static final int MAX_JSON_LENGTH = 8000;
    private static final List<String> SENSITIVE_KEYS = List.of(
            "password",
            "passwd",
            "secret",
            "jwt",
            "token",
            "accesstoken",
            "refreshtoken",
            "authorization",
            "apikey",
            "credential",
            "privatekey"
    );
    private static final Pattern JWT_PATTERN = Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._-]+");

    private final ObjectMapper objectMapper;

    public AuditSanitizer() {
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
        this.objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.objectMapper.disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);
    }

    /**
     * Serializa un objeto a JSON enmascarando campos sensibles de forma recursiva.
     *
     * @param payload estado anterior, nuevo estado o argumentos a serializar
     * @return representación JSON sanitizada o {@code null} si el payload es nulo
     */
    public String toSanitizedJson(Object payload) {
        if (payload == null) {
            return null;
        }
        try {
            if (payload instanceof String raw) {
                return truncate(sanitizeText(raw), MAX_JSON_LENGTH);
            }
            JsonNode tree = objectMapper.valueToTree(payload);
            JsonNode sanitized = sanitizeNode(tree);
            return truncate(objectMapper.writeValueAsString(sanitized), MAX_JSON_LENGTH);
        } catch (Exception ex) {
            return "{\"serializationError\":\"unserializable_payload\"}";
        }
    }

    /**
     * Redacta tokens JWT o encabezados Bearer presentes en cadenas de texto libre.
     *
     * @param raw texto original
     * @return texto limpio sin secretos ni tokens visibles
     */
    public String sanitizeText(String raw) {
        if (raw == null) {
            return null;
        }
        String withoutBearer = BEARER_PATTERN.matcher(raw).replaceAll("Bearer " + REDACTED);
        return JWT_PATTERN.matcher(withoutBearer).replaceAll(REDACTED);
    }

    private JsonNode sanitizeNode(JsonNode node) {
        if (node == null || node.isNull()) {
            return node;
        }
        if (node.isObject()) {
            ObjectNode objectNode = (ObjectNode) node;
            Iterator<Map.Entry<String, JsonNode>> fields = objectNode.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (isSensitiveField(entry.getKey())) {
                    entry.setValue(objectNode.textNode(REDACTED));
                } else {
                    entry.setValue(sanitizeNode(entry.getValue()));
                }
            }
            return objectNode;
        }
        if (node.isArray()) {
            ArrayNode arrayNode = (ArrayNode) node;
            for (int i = 0; i < arrayNode.size(); i++) {
                arrayNode.set(i, sanitizeNode(arrayNode.get(i)));
            }
            return arrayNode;
        }
        if (node.isTextual()) {
            return objectMapper.getNodeFactory().textNode(sanitizeText(node.asText()));
        }
        return node;
    }

    private boolean isSensitiveField(String fieldName) {
        if (fieldName == null) {
            return false;
        }
        String normalized = fieldName.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
        return SENSITIVE_KEYS.stream().anyMatch(normalized::contains);
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength - 3) + "...";
    }
}
