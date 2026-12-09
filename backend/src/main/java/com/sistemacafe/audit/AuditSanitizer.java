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
 * Componente de seguridad encargado de sanitizar cargas útiles (payloads) y cadenas de texto
 * antes de persistirlas en el registro de auditoría, previniendo la exposición accidental de
 * contraseñas, secretos, claves API o tokens JWT/Bearer.
 *
 * <p>Combina dos mecanismos complementarios:
 * <ol>
 *   <li>Recorrido recursivo del árbol JSON para reemplazar valores de claves sensibles por {@code [REDACTED]}.</li>
 *   <li>Detección mediante expresiones regulares de encabezados {@code Bearer} y estructuras JWT ({@code eyJ...})
 *       dentro de texto libre o atributos textuales anidados.</li>
 * </ol>
 */
@Component
public class AuditSanitizer {

    /** Marcador uniforme utilizado para sustituir cualquier valor confidencial detectado. */
    private static final String REDACTED = "[REDACTED]";

    /** Límite máximo de caracteres permitido para el JSON serializado en columna de auditoría. */
    private static final int MAX_JSON_LENGTH = 8000;

    /** Lista normalizada de nombres de atributos considerados sensibles en estructuras JSON. */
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

    /** Patrón que identifica tokens JWT codificados en Base64URL de tres segmentos. */
    private static final Pattern JWT_PATTERN = Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");

    /** Patrón insensible a mayúsculas que detecta credenciales en esquema HTTP Bearer. */
    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._-]+");

    /** Mapper aislado dedicado exclusivamente a serialización segura con soporte para {@code java.time}. */
    private final ObjectMapper objectMapper;

    /**
     * Inicializa un {@link ObjectMapper} dedicado con soporte para fechas ISO-8601
     * y tolerancia a objetos vacíos durante la inspección de auditoría.
     */
    public AuditSanitizer() {
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
        this.objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.objectMapper.disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);
    }

    /**
     * Serializa un objeto a JSON enmascarando campos sensibles y tokens de forma recursiva.
     *
     * @param payload estado anterior, nuevo estado o argumentos a serializar
     * @return representación JSON sanitizada y acotada a {@value MAX_JSON_LENGTH} caracteres,
     *         o {@code null} si el payload es nulo
     */
    public String toSanitizedJson(Object payload) {
        // Paso 1: Retornar null directamente cuando no existe estado que serializar.
        if (payload == null) {
            return null;
        }
        try {
            // Paso 2: Si el payload ya es texto plano, redactar tokens embebidos y acortar longitud.
            if (payload instanceof String raw) {
                return truncate(sanitizeText(raw), MAX_JSON_LENGTH);
            }
            // Paso 3: Convertir el objeto a árbol JSON editable, limpiar nodos sensibles y serializar.
            JsonNode tree = objectMapper.valueToTree(payload);
            JsonNode sanitized = sanitizeNode(tree);
            return truncate(objectMapper.writeValueAsString(sanitized), MAX_JSON_LENGTH);
        } catch (Exception ex) {
            // Paso 4: Devolver un marcador seguro si algún tipo no es serializable por Jackson.
            return "{\"serializationError\":\"unserializable_payload\"}";
        }
    }

    /**
     * Redacta tokens JWT o encabezados {@code Bearer} presentes en cadenas de texto libre.
     *
     * @param raw texto original potencialmente expuesto
     * @return texto limpio sin secretos ni tokens visibles, o {@code null} si la entrada es nula
     */
    public String sanitizeText(String raw) {
        if (raw == null) {
            return null;
        }
        // Paso 1: Ocultar credenciales precedidas por el esquema Authorization Bearer.
        String withoutBearer = BEARER_PATTERN.matcher(raw).replaceAll("Bearer " + REDACTED);
        // Paso 2: Ocultar cualquier token JWT compacto remanente en la cadena.
        return JWT_PATTERN.matcher(withoutBearer).replaceAll(REDACTED);
    }

    /**
     * Recorre recursivamente nodos JSON (objetos, arreglos y valores textuales) aplicando enmascaramiento.
     *
     * @param node nodo JSON actual del árbol
     * @return nodo sanitizado sin modificar la lógica del DTO original
     */
    private JsonNode sanitizeNode(JsonNode node) {
        // Paso 1: Cortar recursión en nodos nulos.
        if (node == null || node.isNull()) {
            return node;
        }
        // Paso 2: Para objetos JSON, inspeccionar cada clave y enmascarar las coincidentes o descender recursivamente.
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
        // Paso 3: Para arreglos JSON, sanitizar posicionalmente cada elemento contenido.
        if (node.isArray()) {
            ArrayNode arrayNode = (ArrayNode) node;
            for (int i = 0; i < arrayNode.size(); i++) {
                arrayNode.set(i, sanitizeNode(arrayNode.get(i)));
            }
            return arrayNode;
        }
        // Paso 4: Para hojas de texto, aplicar redacción de JWT/Bearer incrustados.
        if (node.isTextual()) {
            return objectMapper.getNodeFactory().textNode(sanitizeText(node.asText()));
        }
        return node;
    }

    /**
     * Evalúa si el nombre de una propiedad JSON corresponde a un dato confidencial
     * normalizando mayúsculas, guiones y guiones bajos.
     *
     * @param fieldName nombre del atributo JSON
     * @return {@code true} si contiene alguna palabra clave sensible definida en {@code SENSITIVE_KEYS}
     */
    private boolean isSensitiveField(String fieldName) {
        if (fieldName == null) {
            return false;
        }
        // Normalizar camelCase, kebab-case y snake_case antes de comparar contra el catálogo de claves sensibles.
        String normalized = fieldName.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
        return SENSITIVE_KEYS.stream().anyMatch(normalized::contains);
    }

    /**
     * Acorta cadenas extensas preservando el sufijo {@code "..."} cuando exceden el límite configurado.
     *
     * @param value texto serializado
     * @param maxLength longitud máxima permitida
     * @return texto original o truncado
     */
    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength - 3) + "...";
    }
}
