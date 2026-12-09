# Plan de Correcciones Técnicas, Auditoría, Documentación y QA — Sistema Café

**De:** Bryam Romero — Coordinador de TI  
**Para:** Juan Huertas — Practicante de TI / Desarrollo  
**Proyecto:** Sistema Café Enterprise (Backend Spring Boot, Frontend React, Servidor/Cliente WebMCP)  
**Fecha de Revisión:** 25 de noviembre de 2026  

---

## 1. Evaluación General

Juan, a nivel estructural el proyecto **Sistema Café** presenta una base sólida en su arquitectura multicapa, separación de microservicios e integración de caché con Redis. Se destaca de manera positiva el esfuerzo técnico y la iniciativa aplicada en la integración de **MCP / WebMCP** y co-navegación visual con el agente de IA.

No obstante, para llevar la solución a un estándar **Clean Code**, sostenible y listo para producción empresarial, se han identificado debilidades arquitectónicas, inconsistencias de configuración, bugs visuales en el frontend y la ausencia de entregables obligatorios de diseño y aseguramiento de calidad (QA).

Este documento establece las **correcciones técnicas obligatorias**, las **mejoras de auditoría** y **dos cronogramas separados**:
1. **Plazo 1 (Máximo 2 días):** Correcciones de código, arquitectura, seguridad, IA, `.env` y auditoría.
2. **Plazo 2 (Plazo adicional tras el cierre técnico):** Entregables faltantes de arquitectura y certificación QA (Diagrama Entidad-Relación, Diagramas de Secuencia y Pruebas de QA).

---

## 2. Hallazgos y Correcciones Obligatorias (Plazo 1)

### 2.1 Backend — Estandarización de Respuestas HTTP (`ResponseWrapper` / `ApiResponse<T>`)
- **Hallazgo:** Actualmente los controladores (`AuthController`, `ProductController`, `CustomerController`, `OrderController`, `DashboardController`, `UserController`) retornan DTOs directamente, `Page<T>`, `List<T>` o `ResponseEntity<Void>` sin una envoltura estándar uniforme. Esto dificulta la trazabilidad, la paginación consistente y el consumo homogéneo desde clientes externos/WebMCP.
- **Corrección requerida:**
  - Implementar una clase genérica `ApiResponse<T>` (y `PagedResponse<T>` para listados) en `com.sistemacafe.dto.common`:
    - Campos estándar: `success` (`boolean`), `status` (`int`), `message` (`String`), `data` (`T`), `meta` (paginación/conteos), `traceId` (`String`) y `timestamp` (`Instant`/`LocalDateTime`).
  - Refactorizar **todos** los endpoints REST para responder bajo este contrato unificado con los códigos HTTP semánticos correctos (`200`, `201`, `204`/`200` consistente).
  - Actualizar los adaptadores de consumo en `frontend/src/services/` y en `cliente_service_mcp` / `servidor_service_mcp`.

### 2.2 Backend — Robustecimiento del Control de Excepciones
- **Hallazgo:** El paquete `com.sistemacafe.exception` (`GlobalExceptionHandler`, `BusinessRuleException`, `ResourceNotFoundException`) es básico/vago y delega varios fallos al manejador genérico `Exception.class` devolviendo mensajes crudos internos (`"Ocurrió un error interno en el servidor: " + ex.getMessage()`), lo cual expone detalles internos y no diferencia fallos de negocio o infraestructura.
- **Corrección requerida:**
  - Crear excepciones de dominio específicas con código de error de negocio (`errorCode`):
    - `InsufficientStockException` (`422` / `409`)
    - `InvalidOrderTransitionException` (`422`)
    - `DuplicateResourceException` (`409 Conflict`)
    - `UnauthorizedOperationException` / `InvalidTokenException` (`401`)
    - `ExternalServiceException` (`502/503` para fallos de Redis/servicios externos)
  - Ampliar `ErrorResponse` con `errorCode`, `traceId` y lista estructurada de detalles/campos.
  - Agregar `@ExceptionHandler` dedicados en `GlobalExceptionHandler` para:
    - `DataIntegrityViolationException` (violación de llaves únicas/FK en PostgreSQL sin exponer SQL).
    - `HttpRequestMethodNotSupportedException` (`405`), `NoResourceFoundException` (`404`), `MissingServletRequestParameterException` (`400`), `MethodArgumentTypeMismatchException` (`400`).
    - `ExpiredJwtException` / `JwtException` (`401`) y `OptimisticLockingFailureException` (`409` por `@Version` de `AuditableEntity`).
  - Nunca exponer stacktraces ni `ex.getMessage()` sin filtrar en respuestas `500`.

### 2.3 Backend — Patrón `Service` / `ServiceImpl` y Clean Code (MVC + SOLID)
- **Hallazgo:** Las clases en `com.sistemacafe.service` (`AuthService`, `ProductService`, `CustomerService`, `OrderService`, `DashboardService`, `UserManagementService`) son implementaciones concretas inyectadas directamente en los controladores, rompiendo el principio de Inversión de Dependencias (DIP) y alejándose de la estructura estándar `Service` (interfaz) / `ServiceImpl` (implementación).
- **Corrección requerida:**
  - Definir interfaces de contrato en `com.sistemacafe.service` (`AuthService`, `ProductService`, `CustomerService`, `OrderService`, `DashboardService`, `UserManagementService`).
  - Mover las implementaciones a `com.sistemacafe.service.impl` (`AuthServiceImpl`, `ProductServiceImpl`, etc.).
  - Aplicar Clean Code estricto: métodos cortos con responsabilidad única, extracción de validaciones privadas, Javadoc en contratos de servicio y eliminación de lógica repetida (por ejemplo, resolución de entidades y normalización de textos).

### 2.4 Backend — Desacoplamiento de Roles Quemados (Escalabilidad para +40 Roles)
- **Hallazgo:** Los controladores contienen anotaciones con roles quemados en texto plano (`@PreAuthorize("hasRole('ADMIN')")`, `@PreAuthorize("hasAnyRole('ADMIN', 'BARISTA')")`). Si la empresa escala a más de 40 roles (ej. *Cajero*, *Supervisor Sucursal Norte*, *Auditor Financiero*, *Jefe de Bodega*, *Tostador*, *Contador*, etc.), mantener los controladores resulta insostenible y obliga a recompilar el código ante cada cambio organizacional.
- **Corrección requerida:**
  - Implementar un modelo **RBAC + Permisos Granulares (PBAC)** persistido en base de datos:
    - Nuevas entidades: `Permission` (ej. `PRODUCT_CREATE`, `PRODUCT_READ`, `STOCK_ADJUST`, `ORDER_STATUS_UPDATE`, `STAFF_BARISTA_MANAGE`, `DASHBOARD_VIEW`, `AUDIT_VIEW`) y relación `roles_permissions` (`ManyToMany`).
    - Incluir los permisos efectivos en la carga de autoridades (`UserPrincipal.getAuthorities()`).
  - Reemplazar los nombres de rol quemados en todos los controladores por evaluación basada en permisos/capacidades (por ejemplo `@PreAuthorize("hasAuthority('PRODUCT_CREATE')")` o un bean evaluador `@PreAuthorize("@authz.can('PRODUCT_CREATE')")`), de manera que crear el rol #41 en BD solo requiera asignarle permisos existentes sin tocar una línea de Java en controladores.

### 2.5 Frontend — Corrección de Bugs en Cards
- **Hallazgo:** Se evidencian defectos visuales y de usabilidad en las tarjetas (`cards`) del aplicativo (`CustomerStorePage.tsx`, `DashboardPage.tsx`, `CustomerOrdersPage.tsx`, `index.css`):
  1. En `CustomerStorePage.tsx`, la clase `.product-card-interactive` aplica `overflow: hidden`, lo que recorta elementos flotantes/animados como `.floating-plus-one` (`top: -8px`) y sombras/anillos de enfoque.
  2. Títulos y descripciones de distinta longitud desalinean la altura interna y el pie de precio/botón entre tarjetas vecinas en la misma fila del grid (falta `line-clamp` y estructura flex uniforme).
  3. Las imágenes (`<img>`) carecen de manejador `onError` para sustituir URLs rotas o lentas por una imagen local de respaldo sin mostrar íconos de imagen rota.
  4. En las cards del catálogo de tienda se expone el código técnico interno (`SKU: PRD-...`) al cliente final cuando debería reservarse para la vista operativa/administrativa.
  5. En móvil y tablets, revisar el espaciado y apilamiento de cards de resumen en `/carritocliente` y `/my-orders` para evitar cortes horizontales.
- **Corrección requerida:** Corregir el CSS y JSX de todas las cards afectadas garantizando uniformidad visual, fallback de imágenes, truncado elegante con elipsis y separación visual entre vista pública y operativa.

### 2.6 Agente IA / WebMCP — Información Pública del Negocio y Estructura Organizacional por Rol
- **Hallazgo:** Actualmente el agente en `cliente_service_mcp` (`gemini_service.py`) y sus herramientas (`servidor_service_mcp`) se limitan al catálogo, stock y pedidos básicos. Carecen de contexto institucional del negocio y no informan sobre los miembros o estructura organizacional según el rol del usuario autenticado.
- **Corrección requerida:**
  - Incorporar una **base de conocimiento pública estructurada del negocio** (vía contexto/herramienta MCP dedicada, ej. `consultar_info_negocio`): historia de la cafetería, sucursales, horarios de atención, métodos de pago aceptados, políticas de devolución/facturación, programa de lealtad (niveles Bronce, Plata, Oro, Platino) y canales de contacto.
  - Incorporar una herramienta/servicio de **estructura organizacional y directorio de personal controlado por rol (`consultar_estructura_organizacional`)**:
    - **Rol Cliente (`ROLE_CUSTOMER` / Visitante):** Solo recibe información pública (áreas de atención al cliente, horarios de barra, canales de soporte y equipo público autorizado). **Nunca** expone usuarios internos, correos personales ni datos operativos.
    - **Rol Barista (`ROLE_BARISTA`):** Accede al organigrama operativo de tienda (supervisores de turno, coordinación de barra, área de inventario y soporte técnico interno para escalar incidencias).
    - **Rol Administrador (`ROLE_ADMIN`):** Accede a la estructura organizacional completa, responsables por área (Gerencia, Coordinación de TI, Operación/Baristas activos consultados desde BD) y responsabilidades de rol.

### 2.7 Estandarización y Claridad de Archivos `.env`
- **Hallazgo:** Los archivos `.env` / `.env.example` actuales (`/.env.example`, `/servidor_service_mcp/.env.example`) generan confusión y discrepancias:
  - `servidor_service_mcp/.env.example` declara `PORT_MCP=7206` mientras la arquitectura Docker usa `8001` (`MCP_SERVER_PORT`).
  - `README.md` y `.env.example` hacen referencia a `FastAPI` en el cliente MCP cuando la implementación real corre sobre `Starlette + Uvicorn`.
  - Faltan `.env.example` dedicados y documentados para `backend/`, `frontend/`, `cliente_service_mcp/` y `servidor_service_mcp/`, además de distinguir variables de desarrollo local vs Docker Compose.
- **Corrección requerida:**
  - Unificar puertos, nombres de variables (`BACKEND_BASE_URL`, `JWT_SECRET`, `REDIS_HOST`, `MCP_SERVER_URL`, `VITE_API_URL`, etc.) y añadir `.env.example` claros por servicio + archivo raíz completo con comentarios de: obligatoriedad, formato esperado, valor en local vs contenedor y advertencias de seguridad.

### 2.8 Plan de Mejoras Profundas en Auditoría y Trazabilidad
- **Hallazgo:** Actualmente el sistema solo audita campos básicos de fila (`createdAt`, `updatedAt`, `createdBy`, `updatedBy`, `@Version` en `AuditableEntity.java`). No existe bitácora histórica de quién modificó qué dato, desde qué IP, con qué valores anteriores/nuevos ni trazabilidad de comandos ejecutados por el agente IA.
- **Mejoras obligatorias a implementar:**
  1. **Tabla y Entidad Inmutable `AuditLog` (`audit_logs`):**
     - Campos mínimos: `id`, `timestamp`, `actorUsername`, `actorRole`, `actionType` (`CREATE`, `UPDATE`, `DELETE`, `STATUS_CHANGE`, `STOCK_ADJUST`, `LOGIN_SUCCESS`, `LOGIN_FAILURE`, `ACCESS_DENIED`, `AI_TOOL_EXECUTION`), `entityName`, `entityId`, `previousStateJson`, `newStateJson`, `ipAddress`, `userAgent`, `httpMethod`, `endpoint`, `httpStatus`, `traceId`.
  2. **Trazabilidad por Petición (`CorrelationIdFilter` + SLF4J MDC):**
     - Generar/propagar un `X-Correlation-Id` en cada petición HTTP y reflejarlo en logs de `backend`, `servidor_service_mcp` y `cliente_service_mcp`.
  3. **Auditoría Automática vía AOP / Eventos de Seguridad:**
     - Crear anotación `@Audited` con Spring AOP para capturar eventos críticos de negocio (creación/baja de productos, cambios de precio, ajustes manuales de stock, cambios de estado y cancelaciones de órdenes, alta/suspensión de baristas).
     - Escuchar `AuthenticationSuccessEvent` y `AbstractAuthenticationFailureEvent` para auditar intentos de acceso y bloqueos.
  4. **Auditoría de Acciones del Agente IA (MCP):**
     - Persistir o reenviar al backend cada ejecución de herramienta crítica hecha por Gemini/MCP junto con el usuario que la originó y el `riskScore` del `PromptShield`.
  5. **Endpoint y Visor de Auditoría (Solo Permiso `AUDIT_READ`):**
     - Exponer `GET /api/v1/audit-logs` paginado y filtrable por usuario, acción, entidad y rango de fechas, sanitizando siempre cualquier secreto (cero contraseñas o JWT en el JSON de auditoría).

---

## 3. Cronograma 1 — Correcciones Técnicas y Auditoría (Máximo 2 Días)

> **Nota del Coordinador:** Es un cronograma exigente orientado a resultados en 48 horas, pero con **pausas de descanso definidas y descanso nocturno completo** para mantener claridad mental y calidad de código sin caer en errores por fatiga.

### Día 1: Núcleo Backend (Contratos HTTP, Excepciones, Clean Code, Permisos y Auditoría Base)
| Horario | Bloque / Actividad | Entregables Técnicos |
| :--- | :--- | :--- |
| **08:00 – 10:30** | **Bloque 1:** Estandarización HTTP & Excepciones | `ApiResponse<T>`, `PagedResponse<T>`, nuevas excepciones de dominio y ampliación de `GlobalExceptionHandler` + actualización de controladores. |
| **10:30 – 10:50** | *Descanso breve (20 min)* | Pausa activa, hidratación y desconexión de pantalla. |
| **10:50 – 13:00** | **Bloque 2:** Refactorización `Service` / `ServiceImpl` | Interfaces en `service/`, implementaciones en `service/impl/`, limpieza Clean Code y ajuste de inyecciones y tests existentes. |
| **13:00 – 14:15** | *Almuerzo y descanso (1h 15m)* | Desconexión total antes de la jornada de la tarde. |
| **14:15 – 16:45** | **Bloque 3:** Sistema Dinámico de Permisos (+40 roles) | Entidades `Permission` / `RolePermission`, `DataInitializer` de permisos base, reemplazo de roles quemados en controladores y pruebas de seguridad. |
| **16:45 – 17:05** | *Descanso breve (20 min)* | Pausa de tarde. |
| **17:05 – 19:00** | **Bloque 4:** Arquitectura de Auditoría (`AuditLog` + MDC) | Entidad `AuditLog`, repositorio, `CorrelationIdFilter`, aspecto `@Audited` y listeners de autenticación + sanitización de datos sensibles. |
| **19:00 en adelante** | *Descanso nocturno obligatorio* | Cierre de jornada y reposo mínimo de 8 horas. |

### Día 2: Frontend Cards, Agente IA/WebMCP, `.env` y Verificación Integral
| Horario | Bloque / Actividad | Entregables Técnicos |
| :--- | :--- | :--- |
| **08:00 – 10:15** | **Bloque 5:** Corrección de Cards en Frontend | Ajuste de `CustomerStorePage`, `CustomerCartPage`, `CustomerOrdersPage`, `DashboardPage` e `index.css` (overflow, line-clamp, `onError`, ocultar SKU público, responsive) y adaptadores `ApiResponse<T>`. |
| **10:15 – 10:35** | *Descanso breve (20 min)* | Pausa activa. |
| **10:35 – 13:00** | **Bloque 6:** Agente IA / WebMCP (Negocio + Organigrama) | Tools y contexto de información pública del negocio + directorio organizacional filtrado estrictamente por rol (`CUSTOMER`, `BARISTA`, `ADMIN`) y auditoría de tools IA. |
| **13:00 – 14:15** | *Almuerzo y descanso (1h 15m)* | Almuerzo y pausa. |
| **14:15 – 15:45** | **Bloque 7:** Estandarización de `.env` y Visor de Auditoría | Limpieza de `.env.example` en raíz y subproyectos, sincronización de puertos (`8001`, `8000`, `8088`, `3000`), y endpoint `GET /api/v1/audit-logs`. |
| **15:45 – 16:05** | *Descanso breve (20 min)* | Pausa previa al cierre técnico. |
| **16:05 – 18:30** | **Bloque 8:** Compilación, Tests Unitarios y Despliegue Docker | Ejecutar `mvn test`, `npm test`, `npm run build`, `pytest` y validar todos los contenedores saludables (`docker compose up --build -d`) + push en rama/commits en español. |

---

## 4. Entregables Faltantes y Cronograma 2 — Documentación y QA (Plazo Adicional)

Durante la revisión también se constató que **no se entregaron** los artefactos formales de modelado y aseguramiento de calidad exigidos para validar el proyecto ante Coordinación de TI:

1. **Diagrama Entidad-Relación (DER) Completo:**
   - Debe incluir todas las tablas reales (`users`, `roles`, `permissions`, `role_permissions`, `user_roles`, `customers`, `products`, `orders`, `order_items`, `audit_logs`), llaves primarias/foráneas, cardinalidades exactas (`1:N`, `N:M`), tipos de dato e índices.
2. **Diagramas de Secuencia (UML):**
   - Mínimo 5 flujos end-to-end documentados en Mermaid / PlantUML / Draw.io:
     1. Autenticación, emisión JWT y verificación de permisos dinámicos.
     2. Exploración visitante -> carrito -> registro/login obligatorio -> transferencia de carrito -> facturación e inventario atómico.
     3. Gestión de comandas por Barista y cambio de estados con invalidación de caché Redis.
     4. Registro y gestión de Baristas por Administrador (con registro en `audit_logs`).
     5. Flujo completo del Agente IA / WebMCP (`PromptShield` -> `Gemini` -> `servidor_service_mcp` -> `ui_actions` + auditoría).
3. **Dossier y Evidencia de Pruebas de QA del Aplicativo:**
   - Plan de Pruebas QA (`qa-plan.md` o documento equivalente).
   - Matriz de Casos de Prueba (funcionales positivos, negativos/límites, matriz RBAC por rol, pruebas de Prompt Injection en chatbot y pruebas de regresión sobre cards/responsive).
   - Evidencia de ejecución E2E sobre el sistema levantado en Docker (capturas de pantalla antes/después o bitácora detallada de resultados `PASS/FAIL` por módulo).

### Cronograma 2: Plazo Exclusivo para Entregables de Diseño y QA (Días 3 y 4 — 1.5 días efectivos)

| Día / Horario | Actividad | Entregable Verificable | Criterio de Aprobación (TI) |
| :--- | :--- | :--- | :--- |
| **Día 3 · 08:30 – 12:30** | Modelado del **Diagrama Entidad-Relación (DER)** final | Archivo en `docs/architecture/DER_SistemaCafe.md` (Mermaid + imagen exportada PNG/SVG). | Coincidencia 100% con entidades JPA y tablas en PostgreSQL (incluidos permisos y `audit_logs`). |
| **Día 3 · 14:00 – 18:00** | Elaboración de **Diagramas de Secuencia** | Archivo en `docs/architecture/Diagramas_Secuencia.md` cubriendo los 5 flujos críticos. | Participantes, llamadas HTTP/MCP, validaciones de seguridad y respuestas fieles al código real. |
| **Día 4 · 08:30 – 13:00** | Ejecución formal de **Pruebas QA E2E & Matriz RBAC/UI** | Matriz de pruebas ejecutada + carpeta `docs/qa/` con evidencias y reporte final de calidad. | 100% de flujos críticos probados como usuario humano en navegador (`http://localhost:3000`), 0 errores bloqueantes y verificación de logs de auditoría. |
| **Día 4 · 14:30 – 15:30** | Revisión y sustentación ante Coordinación de TI | Sesión de demo técnica y entrega formal a **Bryam Romero**. | Visto bueno final de Coordinación de TI. |

---

*Cualquier bloqueo técnico durante cualquiera de los dos plazos debe escalarse oportunamente con evidencia de logs o traza de error antes de finalizar el bloque horario asignado.*
