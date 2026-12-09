# Arquitectura Completa y Mapa de Archivos — Sistema Café Enterprise

> Documento técnico integral del funcionamiento actual de **Sistema Café**, detallando la arquitectura por capas, los flujos entre servicios y la responsabilidad exacta de cada archivo del repositorio (`backend`, `frontend`, `cliente_service_mcp`, `servidor_service_mcp`, `docker` y raíz).

---

## 1. Visión General y Topología de Contenedores

Sistema Café opera como una arquitectura distribuida de **6 contenedores** comunicados en la red Docker `coffee_enterprise_network` (definida en `docker-compose.yml`):

| Servicio / Contenedor | Tecnología Principal | Puerto Host → Contenedor | Función |
| :--- | :--- | :---: | :--- |
| `coffee-frontend` | React 19 + TypeScript + Vite + Nginx | `3000` → `80` | SPA web pública/administrativa y reverse proxy `/api` + `/api/chat` + `/mcp/` |
| `coffee-backend` | Java 17 + Spring Boot 3.3.5 + JPA + Security | `8088` → `8080` | Núcleo transaccional REST, PBAC, JWT, caché Redis y bitácora inmutable |
| `coffee-mcp-client` | Python 3.12 + Starlette + Uvicorn | `8000` → `8000` | Orquestador IA (Gemini API / fallback local), guardrails de seguridad y auditoría IA |
| `coffee-mcp-server` | Java 17 + Spring Boot 3.4.5 + Spring AI WebFlux | `8001` → `8001` | Servidor MCP (SSE `/mcp/sse` y puente REST `/api/tools/call`) con 27 herramientas |
| `coffee-postgres` | PostgreSQL 16 Alpine | `5432` → `5432` | Persistencia relacional de usuarios, roles, permisos, productos, órdenes y auditoría |
| `coffee-redis` | Redis 7.2 Alpine | `6379` → `6379` | Caché de backend + memoria conversacional (`DB 0`) + confirmaciones 2FA (`DB 1`) |

---

## 2. Cómo Funciona el Sistema Actualmente (Flujos Principales)

### 2.1 Autenticación, JWT y Autorización PBAC (Permission-Based Access Control)
1. El cliente o usuario se autentica en `POST /api/v1/auth/login` o se registra en `POST /api/v1/auth/register`.
2. `JwtService` genera `accessToken` (24h) y `refreshToken` (7d) firmados con `HS256` (`JWT_SECRET` compartido entre `backend` y `cliente_service_mcp`).
3. Cada petición protegida pasa por:
   - `CorrelationIdFilter` → lee/genera `X-Correlation-Id`, lo almacena en SLF4J `MDC` (`traceId`) y lo devuelve en el header HTTP y en `ApiResponse<T>` / `ErrorResponse`.
   - `JwtAuthenticationFilter` → valida el JWT y carga `UserPrincipal` con los roles **y** los **23 permisos granulares** (`PRODUCT_READ`, `PRODUCT_CREATE`, `ORDER_READ`, `ORDER_LIST`, `CUSTOMER_READ`, `CUSTOMER_LIST`, `AUDIT_READ`, `AUDIT_WRITE`, `STAFF_BARISTA_MANAGE`, etc.).
4. **Seguridad de perfil y anti-IDOR:**
   - Las vistas del cliente (`CustomerStorePage`, `CustomerCartPage`, `CustomerOrdersPage`) consultan exclusivamente `GET /api/v1/customers/me` (resuelve o inicializa automáticamente el perfil `BRONZE` del usuario autenticado sin exponer correos ni IDs en la URL) y `GET /api/v1/orders/my-orders`.
   - `AuthenticatedAccessHelper` valida en `CustomerServiceImpl` y `OrderServiceImpl` que un cliente sin permisos de staff (`CUSTOMER_LIST` / `ORDER_LIST`) nunca pueda leer fichas u órdenes de terceros (responde `403` y registra `ACCESS_DENIED`).

### 2.2 Estandarización HTTP y Manejo de Excepciones
- Todos los controladores devuelven `ResponseEntity<ApiResponse<T>>` (`success`, `status`, `message`, `data`, `meta`, `traceId`, `timestamp`) o `PagedResponse<T>` para paginación.
- `GlobalExceptionHandler` captura excepciones de dominio (`InsufficientStockException`, `InvalidOrderTransitionException`, `DuplicateResourceException`, `UnauthorizedOperationException`, `InvalidTokenException`, `ExternalServiceException`, `ResourceNotFoundException`, `BusinessRuleException`), errores JWT, conflictos JPA (`409`) y fallos `500` (enmascarando el stacktrace al cliente y logueando con `traceId`).

### 2.3 Trazabilidad y Auditoría Inmutable (`AuditLog` + AOP)
- `AuditAspect` intercepta métodos anotados con `@Audited` en catálogo, órdenes, clientes y gestión de baristas, capturando estado previo y posterior saneado (`AuditSanitizer` oculta contraseñas/tokens).
- `SecurityAuditListener` escucha eventos de Spring Security (`LOGIN_SUCCESS`, `LOGIN_FAILURE`, `ACCESS_DENIED`).
- `AuditLogServiceImpl` persiste cada registro en la tabla `audit_logs` con `Propagation.REQUIRES_NEW` para no perder la traza incluso si ocurre rollback en la transacción de negocio.
- `cliente_service_mcp` envía ejecuciones críticas de herramientas IA y bloqueos del firewall (`PromptShield` / `RateLimiter`) a `POST /api/v1/audit-logs/ai-tool` (autoridad `AUDIT_WRITE`) propagando el mismo `X-Correlation-Id`.
- El frontend consulta la bitácora en `/audit-logs` (`AuditLogsPage`) protegido por el permiso `AUDIT_READ`.

### 2.4 Arquitectura de Redis (Caché, Memoria IA y 2FA)
- **Backend (`RedisConfig`):** Cachea con TTL configurado:
  - `products` (15 min), `product_detail` (30 min), `low_stock_products` (5 min), `dashboard_metrics` (5 min), `coffee_skills` (60 min). `CustomCacheErrorHandler` evita caídas si Redis no responde.
- **Cliente MCP (`cliente_service_mcp`):**
  - **Redis DB 0 (`ConversationMemory`):** Almacena turnos de chat bajo `coffee:chat:history:{client_id}` (TTL `7200s`) con fallback en memoria local.
  - **Redis DB 1 (`PendingActionStore`):** Guarda confirmaciones de dos pasos para acciones críticas masivas bajo `coffee:pending_action:{client_id}` (`TTL: 60s`).
- **Configuración (`docker/redis/redis.conf`):** `maxmemory 256mb`, política `allkeys-lru`, persistencia híbrida RDB + AOF (`appendonly yes`), `16` bases lógicas.

### 2.5 Flujo WebMCP, Agente IA y Frontend SPA
1. El frontend (`CustomerStorePage`, `FloatingChatWidget`, `ChatPage`) sincroniza el carrito por cuenta en `localStorage` (`coffee_cart:{username}` / `coffee_cart:guest`) y dispara `POST /api/chat` con `{ message, current_cart }` más `Bearer <JWT>` y `X-Correlation-Id`.
2. `client_app.py` (Starlette) autentica el JWT (`jwt_auth.py`), extrae `client_id` y `user_role`, y pasa el turno a `CoffeeChatbotAgent`.
3. `PromptShield` evalúa riesgo de prompt injection (`0..100`) y `RateLimiter` aplica Token Bucket (60 rpm).
4. `execute_gemini_agent_loop` inyecta catálogo real y carrito actual, ejecuta Function Calling con Gemini (o fallback determinista local) incluyendo `consultar_info_negocio` y `consultar_estructura_organizacional` filtrada estrictamente por rol (`CUSTOMER`, `BARISTA`, `ADMIN`), emite `ui_actions` (`NAVIGATE`, `TYPE_AND_SEARCH`, `HIGHLIGHT_ELEMENT`) y registra eventos críticos en `/api/v1/audit-logs/ai-tool`.
5. `useSommelierActionDispatcher` y `SommelierHighlighter` aplican en tiempo real la co-navegación visual sobre la interfaz React.

---

## 3. Detalle Completo por Archivo

### 3.1 Raíz, Docker e Integración Continua
| Archivo | Descripción |
| :--- | :--- |
| `docker-compose.yml` | Orquestación de los 6 contenedores (`postgres`, `redis`, `backend`, `mcp-server`, `mcp-client`, `frontend`), puertos estandarizados, healthchecks y red compartida. |
| `.env.example` | Plantilla raíz de variables de entorno (puertos `8088`, `3000`, `8000`, `8001`, credenciales DB, `JWT_SECRET`, `GEMINI_API_KEY`). |
| `.gitignore` | Excluye secretos (`.env`, `**/.env`, `.env.*` salvo `.env.example`), compilados, dependencias, artefactos Playwright y `guia-sustentacion-local.md`. |
| `.dockerignore` | Excluye archivos innecesarios del contexto de build Docker. |
| `README.md` | Documentación principal del proyecto, arquitectura, puertos, despliegue y comandos de prueba. |
| `REPORTE_OPTIMIZACION_AGENTE_IA.md` | Reporte técnico y métricas de optimización de latencia del asistente IA (< 1s, caché multinivel Redis, Fast-Path y streaming SSE). |
| `GITFLOW.md` | Convención de ramas y flujo de commits del repositorio. |
| `docker/redis/redis.conf` | Configuración de límites de memoria (`256mb`), eviction (`allkeys-lru`) y persistencia RDB + AOF de Redis. |
| `.github/workflows/ci.yml` | Pipeline CI para compilación y pruebas automatizadas. |
| `.github/ISSUE_TEMPLATE/bug_report.md` | Plantilla de reporte de fallos en GitHub. |
| `.github/ISSUE_TEMPLATE/feature_request.md` | Plantilla de solicitud de funcionalidades en GitHub. |
| `.github/pull_request_template.md` | Checklist estándar para Pull Requests. |
| `correcciones.md` | Revisión técnica oficial emitida por Coordinación de TI (Plazo 1 y Plazo 2). |
| `plan-correcciones-progreso.md` | Tablero de avance y bitácora por bloques del Plazo 1. |
| `proyecto-estado-progreso.md` | Registro histórico inicial del desarrollo previo a Plazo 1. |
| `errores.md` | Bitácora previa de incidentes detectados en el proyecto. |

---

### 3.2 Backend Core (`backend/`)

#### Configuración y Arranque
| Archivo | Descripción |
| :--- | :--- |
| `backend/pom.xml` | Descriptor Maven: Java 17, Spring Boot 3.3.5, Web, Security, Data JPA, PostgreSQL, H2 (dev/test), Redis, JJWT, OpenAPI/Swagger, AspectJ y Actuator. |
| `backend/Dockerfile` | Build multi-etapa (`maven:3.9.9-eclipse-temurin-21-alpine` → `eclipse-temurin:21-jre-alpine`) con JAR en capas (`JarLauncher`). |
| `backend/.dockerignore` | Exclusiones de build Docker para el backend. |
| `backend/.env.example` | Plantilla local de variables para ejecutar el backend fuera de Compose (`SERVER_PORT=8088`, datasource, Redis, JWT). |
| `backend/src/main/java/com/sistemacafe/SistemaCafeApplication.java` | Clase principal `@SpringBootApplication`. |
| `backend/src/main/resources/application.yml` | Configuración base (puerto `8080`, JPA `open-in-view: false`, Redis, JWT y credenciales iniciales). |
| `backend/src/main/resources/application-dev.yml` | Perfil `dev` con H2 en memoria y consola `/h2-console`. |
| `backend/src/main/resources/application-prod.yml` | Perfil `prod` parametrizado por variables de entorno para PostgreSQL y Redis. |
| `backend/src/main/java/com/sistemacafe/config/AuditConfig.java` | Habilita JPA Auditing (`@EnableJpaAuditing`) y AOP (`@EnableAspectJAutoProxy`). |
| `backend/src/main/java/com/sistemacafe/config/AuditorAwareImpl.java` | Provee el usuario autenticado actual a JPA (`createdBy` / `updatedBy`). |
| `backend/src/main/java/com/sistemacafe/config/RedisConfig.java` | Configura `RedisTemplate` y `RedisCacheManager` con TTL por caché y manejo de errores resiliente. |
| `backend/src/main/java/com/sistemacafe/config/CustomCacheErrorHandler.java` | Tolera fallos temporales de Redis registrando warning sin tumbar peticiones REST. |
| `backend/src/main/java/com/sistemacafe/config/OpenApiConfig.java` | Configura Swagger/OpenAPI con esquema Bearer JWT. |
| `backend/src/main/java/com/sistemacafe/config/SecurityConfig.java` | Cadena de filtros stateless JWT, CORS (`X-Correlation-Id`), endpoints públicos (`/auth/**`, `GET /products/**`) y `@EnableMethodSecurity`. |
| `backend/src/main/java/com/sistemacafe/config/DataInitializer.java` | Siembra idempotente de los 23 permisos PBAC, roles base (`ROLE_ADMIN`, `ROLE_BARISTA`, `ROLE_CUSTOMER`) y cuenta admin inicial sin datos ficticios. |

#### Seguridad y Auditoría (`security/` y `audit/`)
| Archivo | Descripción |
| :--- | :--- |
| `backend/src/main/java/com/sistemacafe/security/PermissionConstants.java` | Constantes tipadas de los 23 permisos granulares PBAC y nombres base de roles. |
| `backend/src/main/java/com/sistemacafe/security/UserPrincipal.java` | `UserDetails` que expone email, estado y autoridades combinadas (roles + permisos efectivos de BD). |
| `backend/src/main/java/com/sistemacafe/security/CustomUserDetailsService.java` | Carga usuarios por username o email junto con roles y permisos con fetch join/transacción. |
| `backend/src/main/java/com/sistemacafe/security/JwtService.java` | Generación, firma HS256, validación y extracción de claims de access/refresh tokens. |
| `backend/src/main/java/com/sistemacafe/security/JwtAuthenticationFilter.java` | Extrae token Bearer del header HTTP y autentica el `SecurityContextHolder`. |
| `backend/src/main/java/com/sistemacafe/security/JwtAuthenticationEntryPoint.java` | Respuesta JSON estándar `401 AUTH_UNAUTHORIZED` con `traceId`. |
| `backend/src/main/java/com/sistemacafe/security/JwtAccessDeniedHandler.java` | Respuesta JSON estándar `403 ACCESS_DENIED` con `traceId`. |
| `backend/src/main/java/com/sistemacafe/security/AuthenticatedAccessHelper.java` | Resuelve identidad JWT actual y aplica verificación anti-IDOR (propietario o staff). |
| `backend/src/main/java/com/sistemacafe/audit/CorrelationIdFilter.java` | Filtro HTTP de mayor precedencia que lee/genera `X-Correlation-Id`, pobla `MDC("traceId")` y lo limpia en `finally`. |
| `backend/src/main/java/com/sistemacafe/audit/Audited.java` | Anotación `@Audited(action, entity)` para auditoría declarativa vía AOP. |
| `backend/src/main/java/com/sistemacafe/audit/AuditAspect.java` | Aspecto `@Around` que captura estado previo/posterior y registra acciones de negocio en `AuditLogService`. |
| `backend/src/main/java/com/sistemacafe/audit/AuditEventCommand.java` | Objeto comando con los metadatos del evento a auditar. |
| `backend/src/main/java/com/sistemacafe/audit/AuditRequestMetadataResolver.java` | Extrae IP, método HTTP, endpoint, actor y `traceId` de la petición actual. |
| `backend/src/main/java/com/sistemacafe/audit/AuditSanitizer.java` | Serializa objetos a JSON ocultando campos sensibles (`password`, `token`, `secret`). |
| `backend/src/main/java/com/sistemacafe/audit/AuditStateResolver.java` | Resuelve snapshots previos y IDs de entidades antes y después de la operación. |
| `backend/src/main/java/com/sistemacafe/audit/SecurityAuditListener.java` | Listener de eventos Spring Security para auditar `LOGIN_SUCCESS`, `LOGIN_FAILURE` y `ACCESS_DENIED`. |

#### Controladores (`controller/`)
| Archivo | Descripción |
| :--- | :--- |
| `backend/src/main/java/com/sistemacafe/controller/AuthController.java` | `/api/v1/auth/login`, `/register` y `/refresh` envueltos en `ApiResponse<AuthResponseDto>`. |
| `backend/src/main/java/com/sistemacafe/controller/ProductController.java` | CRUD de catálogo, búsqueda, stock bajo y ajuste de stock controlados por `PRODUCT_*` y `STOCK_ADJUST`. |
| `backend/src/main/java/com/sistemacafe/controller/CustomerController.java` | `/api/v1/customers/me` (perfil propio seguro) + CRUD y búsqueda protegidos por `CUSTOMER_*`. |
| `backend/src/main/java/com/sistemacafe/controller/OrderController.java` | `/api/v1/orders/my-orders`, checkout, creación, avance de estado y cancelación protegidos por `ORDER_*`. |
| `backend/src/main/java/com/sistemacafe/controller/DashboardController.java` | Métricas ejecutivas en tiempo real (`/api/v1/dashboard/metrics`) bajo `DASHBOARD_VIEW`. |
| `backend/src/main/java/com/sistemacafe/controller/UserController.java` | Gestión exclusiva de baristas (`/api/v1/users/baristas`, activar/desactivar) bajo `STAFF_BARISTA_MANAGE` y `USER_MANAGE`. |
| `backend/src/main/java/com/sistemacafe/controller/AuditLogController.java` | Consulta paginada (`GET /api/v1/audit-logs`, permiso `AUDIT_READ`) y registro IA (`POST /api/v1/audit-logs/ai-tool`, permiso `AUDIT_WRITE`). |

#### Dominio, Repositorios, Mappers, DTOs, Excepciones y Servicios
| Carpeta / Archivo | Descripción |
| :--- | :--- |
| `domain/enums/` | `AuditActionType`, `CustomerTier`, `OrderStatus`, `PaymentMethod`, `ProductCategory`, `RoastLevel`, `RoleType`. |
| `domain/model/` | Entidades JPA: `AuditableEntity` (base auditoría + `@Version`), `User`, `Role`, `Permission`, `Customer`, `Product`, `Order`, `OrderItem`, `AuditLog` (inmutable `@Immutable`). |
| `domain/repository/` | Interfaces `Spring Data JPA` + `JpaSpecificationExecutor` en `AuditLogRepository` para filtrado dinámico. |
| `dto/common/` | `ApiResponse<T>` y `PagedResponse<T>` estandarizados para todas las respuestas HTTP. |
| `dto/` | DTOs tipados de entrada/salida (`AuthResponseDto`, `LoginRequestDto`, `RegisterRequestDto`, `RefreshTokenRequestDto`, `ProductRequestDto`, `ProductResponseDto`, `ProductStockUpdateDto`, `CustomerRequestDto`, `CustomerResponseDto`, `OrderCreateRequestDto`, `GuestCheckoutRequestDto`, `OrderItemRequestDto`, `OrderItemResponseDto`, `OrderResponseDto`, `OrderStatusUpdateDto`, `DashboardMetricDto`, `TopProductDto`, `BaristaCreateRequestDto`, `StaffUserResponseDto`, `AuditLogResponseDto`, `AiAuditLogRequestDto`). |
| `exception/` | `ErrorResponse`, `GlobalExceptionHandler` y excepciones de dominio (`BusinessRuleException`, `DuplicateResourceException`, `ExternalServiceException`, `InsufficientStockException`, `InvalidOrderTransitionException`, `InvalidTokenException`, `ResourceNotFoundException`, `UnauthorizedOperationException`). |
| `mapper/` | `ProductMapper`, `CustomerMapper`, `OrderMapper` para transformación entidad ↔ DTO. |
| `service/` & `service/impl/` | Contratos Javadoc (`AuthService`, `ProductService`, `CustomerService`, `OrderService`, `DashboardService`, `UserManagementService`, `AuditLogService`) e implementaciones desacopladas (`AuthServiceImpl`, `ProductServiceImpl`, `CustomerServiceImpl`, `OrderServiceImpl`, `DashboardServiceImpl`, `UserManagementServiceImpl`, `AuditLogServiceImpl`). |
| `backend/src/test/java/com/sistemacafe/` | 20 clases de prueba JUnit 5 / MockMvc (`SistemaCafeApplicationTests`, `AuthControllerTest`, `AuthServiceTest`, `CustomerControllerTest`, `CustomerServiceTest`, `CustomerOrderOwnershipTest`, `OrderControllerTest`, `OrderRepositoryTest`, `OrderServiceTest`, `ProductControllerTest`, `ProductRepositoryTest`, `ProductServiceTest`, `ProductCacheTest`, `CustomerRepositoryTest`, `JwtServiceTest`, `GlobalExceptionHandlerTest`, `PermissionBasedAccessControlTest`, `SecurityRbacIntegrationTest`, `AuditArchitectureTest`, `RedisConfigTest`) + `application-test.yml`. |

---

### 3.3 Cliente MCP y Orquestador IA (`cliente_service_mcp/`)
| Archivo | Descripción |
| :--- | :--- |
| `cliente_service_mcp/pyproject.toml` | Configuración Python (`pytest`, `asyncio_mode=auto`). |
| `cliente_service_mcp/requirements.txt` | Dependencias (`mcp`, `httpx`, `starlette`, `pydantic`, `uvicorn`, `redis`, `pytest`, `pytest-asyncio`, `pytest-cov`). |
| `cliente_service_mcp/Dockerfile` | Contenedor Python 3.12 non-root en puerto `8000` ejecutando `mcp_service.client.client_app`. |
| `cliente_service_mcp/.dockerignore` / `.env.example` | Exclusiones Docker y plantilla local de variables. |
| `mcp_service/config.py` | Dataclass congelado `Settings` cargado desde variables de entorno. |
| `mcp_service/api_client.py` | Cliente async `BackendApiClient` con `unwrap_api_response`, `extract_paged_content`, `X-Correlation-Id`, `get_baristas` y `record_ai_audit_event`. |
| `mcp_service/business_knowledge.py` | Base verificada del negocio (`get_public_business_info`) y organigrama filtrado por rol (`build_organizational_structure`). |
| `mcp_service/client/client_app.py` | Servidor HTTP ASGI Starlette (`/api/chat`, `/api/tools`, `/healthz`), CORS + `X-Correlation-Id` y validación JWT Zero-Trust. |
| `mcp_service/client/chatbot_agent.py` | Orquestador `CoffeeChatbotAgent`: integra Rate Limiter, PromptShield, memoria Redis, loop agéntico, DLP DataSanitizer y auditoría de tools críticas. |
| `mcp_service/client/gemini_service.py` | Loop de 2 fases con Gemini Function Calling (y fallback determinista local), prompts por rol, `DOMAIN_KEYWORDS`, catálogo en vivo y ejecución de herramientas (`consultar_info_negocio`, `consultar_estructura_organizacional`, etc.). |
| `mcp_service/client/mcp_client.py` | Cliente HTTP para invocar herramientas en `servidor_service_mcp` (`/api/tools/list`, `/api/tools/call`) propagando `X-Correlation-Id`. |
| `mcp_service/client/structured_extractor.py` | Utilidades auxiliares de extracción estructurada para respuestas del modelo. |
| `mcp_service/memory/redis_memory.py` | Memoria conversacional en Redis DB 0 con fallback en memoria. |
| `mcp_service/memory/pending_action_store.py` | Almacén 2FA con TTL de 60 segundos en Redis DB 1 para acciones críticas masivas. |
| `mcp_service/schemas/ui_actions.py` | Esquemas de acciones visuales de co-navegación (`NAVIGATE`, `HIGHLIGHT_ELEMENT`, `TYPE_AND_SEARCH`). |
| `mcp_service/security/jwt_auth.py` | Verificación JWT `HS256` compatible con el backend y extracción segura de `client_id` y rol. |
| `mcp_service/security/prompt_shield.py` | Firewall contra prompt injection, jailbreak y delimitadores falsos (`RiskLevel` + `risk_score`). |
| `mcp_service/security/rate_limiter.py` | Limitador Token Bucket por usuario (`60` peticiones/minuto). |
| `mcp_service/security/data_sanitizer.py` | Sanitización DLP para no filtrar secretos ni trazas internas en respuestas o bitácora. |
| `cliente_service_mcp/tests/` | Suite `pytest` (`conftest.py`, `test_chatbot_agent.py`, `test_mcp_tools.py`, `test_security_shield.py`, `test_business_org_and_audit.py`). |

---

### 3.4 Servidor MCP Spring AI (`servidor_service_mcp/`)
| Archivo | Descripción |
| :--- | :--- |
| `servidor_service_mcp/pom.xml` | Proyecto Maven Java 17 + Spring Boot 3.4.5 + Spring AI MCP Server WebFlux. |
| `servidor_service_mcp/Dockerfile` / `run.sh` / `README.md` / `.env.example` / `.gitignore` | Empaquetado Docker, script de arranque, documentación y plantilla en puerto `8001`. |
| `src/main/resources/application.properties` | Configuración de transporte SSE (`/mcp/sse`, `/mcp/message`), `MCP_SERVER_PORT=8001` y conexión al backend. |
| `src/main/resources/logback-spring.xml` | Formato de logs con soporte de correlación. |
| `com/sistemacafe/mcp/MainApplication.java` | Arranque Spring Boot y registro central `@Bean List<ToolCallback>` (27 herramientas MCP). |
| `com/sistemacafe/mcp/config/CorsConfig.java` | Configuración CORS WebFlux exponiendo `X-Correlation-Id`. |
| `com/sistemacafe/mcp/client/BackendApiClient.java` | Cliente `HttpClient` Java 17 con `unwrapDataNode`, propagación `X-Correlation-Id` vía `MDC`, ajuste de stock y listado de baristas. |
| `com/sistemacafe/mcp/controller/ToolRestController.java` | Puente REST `/healthz`, `/api/tools/list` y `/api/tools/call` con `MDC("traceId")`. |
| `com/sistemacafe/mcp/dto/` | `CoffeeProductDto`, `StockStatusDto`, `OrderTrackDto`, `CustomerLoyaltyDto`, `BrewRecipeDto`, `BlendFormulationDto`, `SystemHealthDto`. |
| `com/sistemacafe/mcp/tools/` | `CatalogTools`, `InventoryTools`, `OrderTools`, `CustomerLoyaltyTools`, `BaristaExtractionTools` y `BusinessOrganizationTools` (`consultar_info_negocio`, `consultar_estructura_organizacional`). |
| `src/test/java/com/sistemacafe/mcp/BusinessOrganizationToolsTest.java` | Pruebas JUnit 5 de conocimiento de negocio, filtrado estricto por rol y unwrapping de `ApiResponse<T>`. |

---

### 3.5 Frontend Web (`frontend/`)
| Archivo | Descripción |
| :--- | :--- |
| `frontend/package.json` / `vite.config.ts` / `tsconfig*.json` / `.oxlintrc.json` | React 19.3.1, TypeScript, Vite 8 (dev port `5173` con proxy `/api` y `/api/chat`), Vitest y Oxlint. |
| `frontend/Dockerfile` / `nginx.conf` / `.env.example` / `index.html` / `README.md` | Build multi-etapa hacia Nginx Alpine (`3000` → `80`) con proxy hacia `coffee-backend`, `coffee-mcp-client` y `coffee-mcp-server`. |
| `frontend/src/main.tsx` / `frontend/src/App.tsx` / `frontend/src/index.css` | Punto de entrada, enrutamiento React Router v7 protegido por PBAC y sistema global de estilos y animaciones. |
| `frontend/src/types/index.ts` | Tipos TypeScript (`User`, `ApiResponse<T>`, `PagedResponse<T>`, `ApiErrorResponse`, `Product`, `Customer`, `Order`, `AuditLogEntry`, etc.). |
| `frontend/src/context/AuthContext.tsx` | Estado de sesión JWT, decodificación de permisos y helper PBAC `hasPermission(permission)`. |
| `frontend/src/context/CartContext.tsx` | Carrito por cuenta (`coffee_cart:{username}` / `guest`), eventos Sommelier y animación `fly-to-cart`. |
| `frontend/src/hooks/useCountUp.ts` | Animación incremental numérica para KPIs del Dashboard. |
| `frontend/src/hooks/useSommelierActionDispatcher.ts` | Ejecuta comandos UI emitidos por el asistente (`NAVIGATE`, `TYPE_AND_SEARCH`, `HIGHLIGHT_ELEMENT`). |
| `frontend/src/utils/imageFallback.ts` | Respaldo inline SVG (`data:image/svg+xml`) y guardia anti-bucle en `onError` de imágenes. |
| `frontend/src/services/` | `api.ts` (Axios + `X-Correlation-Id` + refresh automático + `unwrapApiResponse`/`unwrapPagedResponse`), `authService.ts`, `productService.ts`, `customerService.ts`, `orderService.ts`, `dashboardService.ts`, `baristaService.ts`, `auditService.ts`, `chatService.ts`, `skillService.ts`. |
| `frontend/src/components/layout/` | `Layout.tsx`, `Navbar.tsx`, `Sidebar.tsx` (filtrado dinámico por `hasPermission`), `ProtectedRoute.tsx` (guardia por autenticación/permiso/rol). |
| `frontend/src/components/common/` | `Alert.tsx`, `Badge.tsx`, `CartDrawer.tsx`, `FloatingChatWidget.tsx`, `FlyingCartOverlay.tsx`, `LoadingSpinner.tsx`, `Modal.tsx`, `SommelierHighlighter.tsx`, `StatCard.tsx`. |
| `frontend/src/pages/` | `LoginPage.tsx`, `CustomerStorePage.tsx`, `CustomerCartPage.tsx`, `CustomerOrdersPage.tsx`, `CatalogPage.tsx`, `OrdersPage.tsx`, `CustomersPage.tsx`, `BaristasPage.tsx`, `DashboardPage.tsx`, `AuditLogsPage.tsx`, `ChatPage.tsx`, `SkillsAssistantPage.tsx`. |
| `frontend/src/test/` | `setupTests.ts`, `api.test.ts`, `auth.test.tsx`, `catalog.test.tsx`, `chat.test.tsx`, `customerStore.test.tsx`, `dashboard.test.tsx`, `auditLogs.test.tsx`. |
