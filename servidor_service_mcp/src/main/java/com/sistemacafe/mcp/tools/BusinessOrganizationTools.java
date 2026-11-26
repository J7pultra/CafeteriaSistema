package com.sistemacafe.mcp.tools;

import com.sistemacafe.mcp.client.BackendApiClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * HERRAMIENTAS MCP DE CONOCIMIENTO DEL NEGOCIO Y ESTRUCTURA ORGANIZACIONAL
 * Provee información pública oficial de Sistema Café y organigrama filtrado por rol de acceso.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BusinessOrganizationTools {

    private final BackendApiClient backendClient;

    /**
     * Tool 26: Consultar información pública estructurada del negocio Sistema Café.
     */
    @Tool(
        name = "consultar_info_negocio",
        description = "Retorna información pública verificada de Sistema Café: historia, sucursales, horarios, métodos de pago, políticas de facturación/devoluciones, programa de lealtad y canales de contacto."
    )
    public Map<String, Object> consultarInfoNegocio(
            @ToolParam(description = "Tema específico opcional: historia, sucursales, horarios, pagos, politicas, lealtad, contacto o general", required = false) String tema) {

        String topic = tema != null ? tema.trim().toLowerCase(Locale.ROOT) : "general";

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
     * Tool 27: Consultar estructura organizacional filtrada estrictamente por rol.
     */
    @Tool(
        name = "consultar_estructura_organizacional",
        description = "Retorna la estructura organizacional y responsables de Sistema Café aplicando filtrado estricto según el rol del solicitante (CUSTOMER, BARISTA o ADMIN)."
    )
    public Map<String, Object> consultarEstructuraOrganizacional(
            @ToolParam(description = "Rol del usuario que realiza la consulta (CUSTOMER, BARISTA o ADMIN)") String rolUsuario) {

        String normRole = rolUsuario != null ? rolUsuario.trim().toUpperCase(Locale.ROOT) : "CUSTOMER";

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
