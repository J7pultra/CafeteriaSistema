package com.sistemacafe.mcp.tools;

import com.sistemacafe.mcp.client.BackendApiClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Servicio de herramientas MCP de conocimiento corporativo y estructura organizacional.
 *
 * <p>Expone 2 herramientas anotadas con {@code @Tool}:</p>
 * <ul>
 *   <li>{@code consultar_info_negocio}: base de conocimiento institucional verificada (historia,
 *       sucursales, horarios, pagos, políticas, lealtad y contacto) filtrable por tema.</li>
 *   <li>{@code consultar_estructura_organizacional}: implementa control de visibilidad por rol
 *       (principio de mínimo privilegio entre {@code ADMIN}, {@code BARISTA} y {@code CUSTOMER}).</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BusinessOrganizationTools {

    /** Cliente HTTP hacia el backend usado en consultas {@code ADMIN} para listar baristas registrados. */
    private final BackendApiClient backendClient;

    /**
     * Contrato {@code @Tool("consultar_info_negocio")}: entrega información pública verificada
     * de Sistema Café segmentada por palabra clave de tema o como catálogo completo.
     *
     * <p>Opera sin llamadas de red externas (latencia determinística) evitando alucinaciones del LLM
     * sobre direcciones, horarios, tasas de IVA, reglas de cancelación o canales de soporte.</p>
     *
     * @param tema tema específico opcional ({@code historia}, {@code sucursales}, {@code horarios},
     *             {@code pagos}, {@code politicas}, {@code lealtad}, {@code contacto} o {@code general})
     * @return mapa con {@code temaConsultado} y {@code contenido} estructurado según el filtro
     */
    @Tool(
        name = "consultar_info_negocio",
        description = "Retorna información pública verificada de Sistema Café: historia, sucursales, horarios, métodos de pago, políticas de facturación/devoluciones, programa de lealtad y canales de contacto."
    )
    public Map<String, Object> consultarInfoNegocio(
            @ToolParam(description = "Tema específico opcional: historia, sucursales, horarios, pagos, politicas, lealtad, contacto o general", required = false) String tema) {

        // Normaliza el filtro temático a minúsculas; por defecto retorna el compendio general
        String topic = tema != null ? tema.trim().toLowerCase(Locale.ROOT) : "general";

        // Base factual estructurada y verificada de la operación de Sistema Café
        Map<String, Object> catalog = new LinkedHashMap<>();
        catalog.put("empresa", Map.of(
                "nombre", "Sistema Café",
                "descripcion", "Cafetería de especialidad y repostería artesanal enfocada en trazabilidad de origen, atención ágil en barra y compras digitales con cuenta verificada.",
                "historia", "Fundada en 2021 como laboratorio de tostión y barra de especialidad, Sistema Café integra gestión digital de comandas, catálogo en tiempo real y programa de fidelización para clientes."
        ));
        catalog.put("sucursalesYHorarios", List.of(
                Map.of(
                        "sucursal", "Matriz Centro Histórico",
                        "direccion", "Av. República de El Salvador y Moscú, Local 12",
                        "horarioLunesAViernes", "07:00 - 20:30",
                        "horarioSabadoYDomingo", "08:00 - 19:00"
                ),
                Map.of(
                        "sucursal", "Barra Campus Norte",
                        "direccion", "Av. 10 de Agosto y Colón, Planta Baja",
                        "horarioLunesAViernes", "07:30 - 19:30",
                        "horarioSabadoYDomingo", "09:00 - 17:00"
                )
        ));
        catalog.put("metodosDePago", List.of(
                "Tarjeta de crédito y débito (Visa, Mastercard)",
                "Transferencia bancaria directa con comprobante",
                "Pago en efectivo en caja contra entrega en barra"
        ));
        catalog.put("politicas", Map.of(
                "comprasYRegistro", "Todo pedido y facturación requiere una cuenta de cliente autenticada para proteger la trazabilidad de entregas y prevenir órdenes falsas.",
                "cambiosYDevoluciones", "Si una bebida o producto de repostería presenta defecto de preparación o temperatura inadecuada, se reemplaza de inmediato en barra sin costo adicional dentro de los primeros 15 minutos tras la entrega.",
                "cancelaciones", "Un pedido puede cancelarse únicamente mientras permanezca en estado PENDING antes de iniciar preparación en barra.",
                "facturacion", "Todos los precios mostrados en el catálogo se expresan en USD e incluyen desglose de IVA (12%) al momento del checkout."
        ));
        catalog.put("programaLealtad", List.of(
                Map.of("nivel", "BRONCE", "requisitoPuntos", "0 - 199 pts", "beneficio", "Acumulación estándar de 10 puntos por cada $10 USD de consumo"),
                Map.of("nivel", "PLATA", "requisitoPuntos", "200 - 499 pts", "beneficio", "5% de descuento en bebidas seleccionadas"),
                Map.of("nivel", "ORO", "requisitoPuntos", "500 - 999 pts", "beneficio", "10% de descuento y prioridad en preparación"),
                Map.of("nivel", "PLATINO", "requisitoPuntos", "1000+ pts", "beneficio", "15% de descuento, degustaciones de temporada y atención preferencial")
        ));
        catalog.put("contacto", Map.of(
                "canalDigital", "Asistente de Soporte dentro de la plataforma (/chat)",
                "correoAtencion", "atencion@sistemacafe.local",
                "telefonoAtencion", "+593 2 600 4120",
                "tiemposRespuesta", "Atención inmediata en barra durante horarios operativos"
        ));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("temaConsultado", topic.isBlank() ? "general" : topic);

        // Enrutamiento por coincidencia semántica parcial para responder solo la sección solicitada
        if (topic.contains("hist") || topic.contains("empres") || topic.contains("quienes")) {
            result.put("contenido", catalog.get("empresa"));
        } else if (topic.contains("sucur") || topic.contains("horar") || topic.contains("ubic") || topic.contains("direc")) {
            result.put("contenido", catalog.get("sucursalesYHorarios"));
        } else if (topic.contains("pago") || topic.contains("tarjet") || topic.contains("efect")) {
            result.put("contenido", catalog.get("metodosDePago"));
        } else if (topic.contains("polit") || topic.contains("devol") || topic.contains("factur") || topic.contains("cancel")) {
            result.put("contenido", catalog.get("politicas"));
        } else if (topic.contains("leal") || topic.contains("fidel") || topic.contains("punto") || topic.contains("nivel")) {
            result.put("contenido", catalog.get("programaLealtad"));
        } else if (topic.contains("contact") || topic.contains("tel") || topic.contains("correo")) {
            result.put("contenido", catalog.get("contacto"));
        } else {
            result.put("contenido", catalog);
        }

        return result;
    }

    /**
     * Contrato {@code @Tool("consultar_estructura_organizacional")}: devuelve el organigrama
     * y canales de atención aplicando segregación estricta por rol (fail-closed hacia {@code CUSTOMER}):
     * <ul>
     *   <li>{@code ADMIN}: organigrama directivo/técnico completo más nómina en vivo de baristas
     *       consultada vía {@code GET /api/v1/users/baristas}.</li>
     *   <li>{@code BARISTA}: estructura operativa de turnos y soporte interno sin cuentas administrativas.</li>
     *   <li>{@code CUSTOMER} (o cualquier rol nulo/no reconocido): únicamente canales públicos de atención.</li>
     * </ul>
     *
     * @param rolUsuario rol del solicitante propagado desde el contexto autenticado ({@code CUSTOMER}, {@code BARISTA} o {@code ADMIN})
     * @return mapa estructurado acorde al nivel de acceso autorizado
     */
    @Tool(
        name = "consultar_estructura_organizacional",
        description = "Retorna la estructura organizacional y responsables de Sistema Café aplicando filtrado estricto según el rol del solicitante (CUSTOMER, BARISTA o ADMIN)."
    )
    public Map<String, Object> consultarEstructuraOrganizacional(
            @ToolParam(description = "Rol del usuario que realiza la consulta (CUSTOMER, BARISTA o ADMIN)") String rolUsuario) {

        // Postura fail-closed: cualquier valor nulo o desconocido recae al nivel mínimo CUSTOMER
        String normRole = rolUsuario != null ? rolUsuario.trim().toUpperCase(Locale.ROOT) : "CUSTOMER";

        // Rama ADMIN: expone organigrama completo y consulta en tiempo real los baristas en el backend
        if (normRole.contains("ADMIN")) {
            List<Map<String, Object>> activeBaristas = backendClient.getBaristas().stream()
                    .map(b -> {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("username", b.getOrDefault("username", ""));
                        item.put("enabled", b.getOrDefault("enabled", Boolean.TRUE));
                        item.put("roles", b.getOrDefault("roles", List.of("ROLE_BARISTA")));
                        return item;
                    })
                    .toList();

            Map<String, Object> adminView = new LinkedHashMap<>();
            adminView.put("nivelAcceso", "ADMIN");
            adminView.put("organigrama", List.of(
                    Map.of(
                            "area", "Gerencia General y Dirección Comercial",
                            "responsable", "Dirección Administrativa Sistema Café",
                            "alcance", "Estrategia comercial, precios de catálogo, control financiero y alta/suspensión de personal."
                    ),
                    Map.of(
                            "area", "Coordinación de TI y Seguridad",
                            "responsable", "Bryam Romero (Coordinador de TI)",
                            "alcance", "Gobierno técnico, control de acceso basado en permisos (PBAC), auditoría inmutable y arquitectura de servicios."
                    ),
                    Map.of(
                            "area", "Ingeniería de Software e Integración IA/MCP",
                            "responsable", "Juan Huertas (Practicante / Desarrollo Full-Stack)",
                            "alcance", "Mantenimiento del backend Spring Boot, frontend React, servidores MCP y bitácora operativa."
                    ),
                    Map.of(
                            "area", "Operaciones de Barra y Atención en Turnos",
                            "responsable", "Equipo de Baristas Operativos",
                            "alcance", "Preparación de bebidas, control de calidad de extracción, avance de comandas y verificación de stock diario."
                    )
            ));
            adminView.put("baristasRegistrados", activeBaristas);
            adminView.put("totalBaristas", activeBaristas.size());
            return adminView;
        }

        // Rama BARISTA: expone únicamente estructura operativa de tienda sin cuentas ni datos administrativos
        if (normRole.contains("BARISTA")) {
            Map<String, Object> baristaView = new LinkedHashMap<>();
            baristaView.put("nivelAcceso", "BARISTA");
            baristaView.put("estructuraOperativa", List.of(
                    Map.of(
                            "area", "Supervisión de Barra y Turnos",
                            "canal", "Coordinación de Turno en Barra (/orders)",
                            "funciones", "Asignación de comandas, control de tiempos de preparación y escalamiento de quiebres de stock."
                    ),
                    Map.of(
                            "area", "Estación de Espresso, Filtrados y Repostería",
                            "canal", "Personal de Barra Activo",
                            "funciones", "Calibración de molienda, preparación de pedidos PENDING/PREPARING y entrega en barra READY."
                    ),
                    Map.of(
                            "area", "Soporte Técnico Interno TI",
                            "canal", "Mesa de Ayuda de Coordinación de TI",
                            "funciones", "Reporte de incidencias en POS, impresoras de comandas o accesos operativos (sin datos administrativos externos)."
                    )
            ));
            baristaView.put("notaPrivacidad", "Vista operativa de tienda: las cuentas administrativas y registros de usuarios se gestionan exclusivamente bajo autorización de Administración.");
            return baristaView;
        }

        // Rama pública CUSTOMER: protege la privacidad organizacional exponiendo solo canales de soporte
        Map<String, Object> publicView = new LinkedHashMap<>();
        publicView.put("nivelAcceso", "CUSTOMER");
        publicView.put("canalesAtencion", List.of(
                Map.of(
                        "area", "Equipo de Atención al Cliente y Baristas en Barra",
                        "disponibilidad", "Lunes a Viernes 07:00 - 20:30 | Fines de semana según sucursal",
                        "descripcion", "Personal capacitado en barismo de especialidad listo para asistirle con recomendaciones de menú y entrega de pedidos."
                ),
                Map.of(
                        "area", "Soporte Digital Sistema Café",
                        "disponibilidad", "Vía módulo /chat o correo atencion@sistemacafe.local",
                        "descripcion", "Orientación sobre carrito de compras, estado de pedidos propios, facturación y programa de lealtad."
                )
        ));
        publicView.put("notaPrivacidad", "Por seguridad de la organización, el organigrama interno y cuentas de personal no se exponen en consultas públicas de clientes.");
        return publicView;
    }
}
