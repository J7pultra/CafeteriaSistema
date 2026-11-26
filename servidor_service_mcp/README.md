# Servidor MCP — Sistema Café (`servidor-service-mcp`)

Servidor MCP (Model Context Protocol) implementado con **Java 17**, **Spring Boot 3.4.5** y **Spring AI WebFlux** para exponer 27 herramientas especializadas sobre cafetería, inventario, órdenes, fidelización, extracción de baristas, conocimiento público del negocio y estructura organizacional por rol.

---

## Estructura del Módulo

```text
servidor_service_mcp/
├── pom.xml                                        # Maven + Spring AI MCP Server WebFlux
├── Dockerfile                                     # Imagen multietapa en puerto 8001
├── .env.example                                   # Plantilla de variables (MCP_SERVER_PORT=8001)
└── src/
    ├── main/java/com/sistemacafe/mcp/
    │   ├── MainApplication.java                   # Registro @Bean List<ToolCallback> (27 tools)
    │   ├── client/BackendApiClient.java           # Cliente HTTP con ApiResponse<T> y X-Correlation-Id
    │   ├── config/CorsConfig.java                 # CORS WebFlux + header X-Correlation-Id
    │   ├── controller/ToolRestController.java     # Puente HTTP (/api/tools/list, /api/tools/call, /healthz)
    │   ├── dto/                                   # DTOs tipados de herramientas MCP
    │   └── tools/
    │       ├── CatalogTools.java                  # Búsqueda y CRUD de catálogo
    │       ├── InventoryTools.java                # Stock, alertas y balance de bodega
    │       ├── OrderTools.java                    # Rastreo y actualización de comandas
    │       ├── CustomerLoyaltyTools.java          # Perfil y niveles de fidelización
    │       ├── BaristaExtractionTools.java        # Recetas paramétricas y diagnóstico
    │       └── BusinessOrganizationTools.java     # Info pública del negocio y organigrama por rol
    └── main/resources/application.properties      # Configuración SSE (/mcp/sse) y puerto 8001
```

---

## Transportes y Endpoints

1. **Transporte SSE (Spring AI MCP):**
   - `GET /mcp/sse`: canal de eventos del protocolo MCP.
   - `POST /mcp/message`: envío de mensajes JSON-RPC (`initialize`, `tools/list`, `tools/call`).
2. **Puente HTTP REST (`ToolRestController`):**
   - `GET /healthz`: estado del servidor y conteo de tools (`toolCount: 27`).
   - `GET /api/tools/list`: catálogo de herramientas registradas.
   - `POST /api/tools/call`: invocación directa propagando `X-Correlation-Id` hacia `MDC` y `BackendApiClient`.

---

## Compilación y Ejecución

### Local con Maven (Java 17+)
```bash
mvn test
mvn clean package -DskipTests
java -jar target/servidor-service-mcp.jar
```
Por defecto inicia en el puerto `8001` (`MCP_SERVER_PORT=8001`).

### Docker
```bash
docker build -t coffee-mcp-server .
docker run -p 8001:8001 -e MCP_SERVER_PORT=8001 -e BACKEND_BASE_URL=http://host.docker.internal:8088 coffee-mcp-server
```
