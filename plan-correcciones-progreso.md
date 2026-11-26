# Plan de Ejecución y Progreso — Correcciones Técnicas (Plazo 1)

> **Documento inmutable de seguimiento.** No eliminar ni reescribir el contexto ni la estructura base; actualizar únicamente el resumen de avance, las casillas `[x]` y las bitácoras de cierre de cada bloque.

## Contexto Inmutable (Plazo 1)
- **Evaluador:** Bryam Romero — Coordinador de TI
- **Responsable:** Juan Huertas — Practicante de TI / Desarrollo
- **Origen:** Revisión técnica oficial registrada en `correcciones.md` (Plazo 1: máximo 2 días).
- **Objetivo:** Llevar **Sistema Café Enterprise** a estándar empresarial bajo arquitectura limpia (Clean Code, SOLID, `ApiResponse<T>`, excepciones específicas de dominio, `Service`/`ServiceImpl`, PBAC escalable para +40 roles, trazabilidad `CorrelationId`/MDC + `AuditLog` + AOP, corrección visual de cards en Frontend, agente WebMCP enriquecido por rol y estandarización de `.env`).
- **Restricciones de ejecución:**
  - Trabajar estrictamente un bloque secuencial a la vez (Bloque 1 → Bloque 8).
  - Compilar y aprobar pruebas en cada bloque antes de avanzar al siguiente.
  - Realizar commit atómico en español por bloque, excluyendo siempre `guia-sustentacion-local.md` y archivos `.env`.
  - Cero emojis en código, logs o UI y cero secretos expuestos.

---

## Resumen de Avance Global
- **Avance total:** `100.0%` (`8 / 8` bloques completados)
- **Bloque actual en curso:** Ninguno — **Plazo 1 completado al 100%**
- **Estado:** Todos los bloques (1 al 8) finalizados, probados y verificados en Docker Compose + navegador en vivo

---

## Checklist Detallado por Bloques

### Bloque 1 (`@BackendDev`): Estandarización HTTP (`ApiResponse<T>`) y Control de Excepciones
- [x] Crear `ApiResponse<T>` y `PagedResponse<T>` en `com.sistemacafe.dto.common`
- [x] Refactorizar `AuthController`, `ProductController`, `CustomerController`, `OrderController`, `DashboardController` y `UserController` para retornar `ResponseEntity<ApiResponse<...>>`
- [x] Crear excepciones de dominio (`InsufficientStockException`, `InvalidOrderTransitionException`, `DuplicateResourceException`, `UnauthorizedOperationException`, `InvalidTokenException`, `ExternalServiceException`)
- [x] Ampliar `ErrorResponse` (`success: false`, `status`, `errorCode`, `message`, `details`, `traceId`, `timestamp`)
- [x] Ampliar `GlobalExceptionHandler` con handlers dedicados y enmascaramiento seguro de errores `500` con `traceId`
- [x] Ajustar pruebas unitarias/integración y ejecutar `mvn test` en verde

#### Bitácora Bloque 1
- **Archivos creados:** `ApiResponse.java`, `PagedResponse.java`, `InsufficientStockException.java`, `InvalidOrderTransitionException.java`, `DuplicateResourceException.java`, `UnauthorizedOperationException.java`, `InvalidTokenException.java`, `ExternalServiceException.java`, `GlobalExceptionHandlerTest.java`, `.gitignore` (exclusión de `guia-sustentacion-local.md`).
- **Archivos modificados:** `ErrorResponse.java`, `GlobalExceptionHandler.java`, `JwtAuthenticationEntryPoint.java`, `JwtAccessDeniedHandler.java`, `AuthController.java`, `ProductController.java`, `CustomerController.java`, `OrderController.java`, `DashboardController.java`, `UserController.java`, `AuthService.java`, `ProductService.java`, `CustomerService.java`, `OrderService.java`, `UserManagementService.java`, `AuthControllerTest.java`, `ProductControllerTest.java`, `CustomerControllerTest.java`, `OrderControllerTest.java`, `SecurityRbacIntegrationTest.java`.
- **Resultado de pruebas:** `mvn test` ejecutado con `58` pruebas ejecutadas, `0` fallos, `0` errores, `0` omitidas (`BUILD SUCCESS`).

---

### Bloque 2 (`@BackendDev`): Refactorización `Service` / `ServiceImpl` y Clean Code
- [x] Convertir `AuthService`, `ProductService`, `CustomerService`, `OrderService`, `DashboardService` y `UserManagementService` en interfaces con Javadoc en `com.sistemacafe.service`
- [x] Mover implementaciones a `com.sistemacafe.service.impl` (`*ServiceImpl`)
- [x] Aplicar Clean Code (métodos cohesivos, validaciones privadas, inyección por interfaz en controladores y tests)
- [x] Ejecutar `mvn test` sin regresiones

#### Bitácora Bloque 2
- **Archivos creados:** `AuthServiceImpl.java`, `ProductServiceImpl.java`, `CustomerServiceImpl.java`, `OrderServiceImpl.java`, `DashboardServiceImpl.java`, `UserManagementServiceImpl.java` en `backend/src/main/java/com/sistemacafe/service/impl/`.
- **Archivos modificados:** `AuthService.java`, `ProductService.java`, `CustomerService.java`, `OrderService.java`, `DashboardService.java`, `UserManagementService.java` (convertidos a interfaces con Javadoc); `AuthServiceTest.java`, `ProductServiceTest.java`, `CustomerServiceTest.java`, `OrderServiceTest.java` (inyectando exclusivamente interfaces).
- **Resultado de pruebas:** `mvn test` ejecutado con `58` pruebas ejecutadas, `0` fallos, `0` errores, `0` omitidas (`BUILD SUCCESS`).

---

### Bloque 3 (`@BackendDev`): Desacoplamiento de Roles Quemados (PBAC para +40 Roles)
- [x] Crear entidad `Permission` (`permissions`) y relación `@ManyToMany` `roles_permissions` en `Role`
- [x] Definir permisos granulares del dominio (`PRODUCT_*`, `STOCK_ADJUST`, `ORDER_*`, `CUSTOMER_*`, `STAFF_BARISTA_MANAGE`, `USER_MANAGE`, `DASHBOARD_VIEW`, `AUDIT_*`, `ORG_STRUCTURE_*`)
- [x] Sembrar permisos base e idempotentes por rol en `DataInitializer`
- [x] Exponer permisos efectivos en `UserPrincipal.getAuthorities()`
- [x] Reemplazar todos los `hasRole(...)` / `hasAnyRole(...)` quemados en controladores por evaluación por permiso
- [x] Agregar pruebas de autorización PBAC y ejecutar `mvn test`

#### Bitácora Bloque 3
- **Archivos creados:** `Permission.java`, `PermissionRepository.java`, `PermissionConstants.java`, `PermissionBasedAccessControlTest.java`.
- **Archivos modificados:** `Role.java` (columna `name` extensible a `String` y `@ManyToMany` `roles_permissions`), `RoleRepository.java`, `UserRepository.java`, `DataInitializer.java` (siembra idempotente de 23 permisos y asignación a roles base), `UserPrincipal.java`, `CustomUserDetailsService.java`, `JwtService.java`, `AuthResponseDto.java`, `AuthServiceImpl.java`, `UserManagementServiceImpl.java`, `ProductController.java`, `CustomerController.java`, `OrderController.java`, `DashboardController.java`, `UserController.java`, `SecurityRbacIntegrationTest.java`.
- **Resultado de pruebas:** `mvn test` ejecutado con `60` pruebas ejecutadas, `0` fallos, `0` errores, `0` omitidas (`BUILD SUCCESS`).

---

### Bloque 4 (`@BackendDev`): Arquitectura de Auditoría (`AuditLog`, MDC y AOP)
- [x] Implementar `CorrelationIdFilter` + SLF4J MDC (`traceId`) conectado a `ApiResponse` y `ErrorResponse`
- [x] Crear entidad inmutable `AuditLog` (`audit_logs`), repositorio con `JpaSpecificationExecutor`, `AuditLogService`/`Impl` y sanitizador de secretos
- [x] Implementar `@Audited` + aspecto AOP y listeners de seguridad (`AuthenticationSuccessEvent`, `AbstractAuthenticationFailureEvent`, `AccessDeniedHandler`)
- [x] Exponer `GET /api/v1/audit-logs` (`AUDIT_READ`) y `POST /api/v1/audit-logs/ai-tool`
- [x] Ejecutar `mvn test` en verde

#### Bitácora Bloque 4
- **Archivos creados:** `AuditActionType.java`, `AuditLog.java`, `AuditLogRepository.java`, `AuditLogResponseDto.java`, `AiAuditLogRequestDto.java`, `AuditEventCommand.java`, `AuditSanitizer.java`, `CorrelationIdFilter.java`, `AuditRequestMetadataResolver.java`, `Audited.java`, `AuditStateResolver.java`, `AuditAspect.java`, `SecurityAuditListener.java`, `AuditLogService.java`, `AuditLogServiceImpl.java`, `AuditLogController.java`, `AuditArchitectureTest.java`.
- **Archivos modificados:** `pom.xml` (`spring-boot-starter-aop`), `SecurityConfig.java` (CORS `X-Correlation-Id`), `DataInitializer.java` (`AUDIT_WRITE` para `ROLE_BARISTA`), `JwtAccessDeniedHandler.java`, `GlobalExceptionHandler.java` (registro de `ACCESS_DENIED`), `ProductServiceImpl.java`, `OrderServiceImpl.java`, `CustomerServiceImpl.java`, `UserManagementServiceImpl.java` (anotación `@Audited`).
- **Resultado de pruebas:** `mvn test` ejecutado con `66` pruebas ejecutadas, `0` fallos, `0` errores, `0` omitidas (`BUILD SUCCESS`).

---

### Bloque 5 (`@FrontendDev`): Adaptadores `ApiResponse<T>`, Corrección de Cards y Visor de Auditoría
- [x] Actualizar clientes en `frontend/src/services/` para `ApiResponse<T>`, `PagedResponse<T>`, `ErrorResponse` y `X-Correlation-Id`
- [x] Corregir bugs visuales en cards (`overflow: hidden` solo en contenedor de imagen, `flex flex-col h-full`, `line-clamp-2`, `mt-auto`, `onError` fallback, ocultar SKU en tienda pública, responsive móvil/tablet)
- [x] Crear vista de Auditoría visible solo con `AUDIT_READ` conectada a `GET /api/v1/audit-logs`
- [x] Ejecutar `npm test` y `npm run build` sin errores

#### Bitácora Bloque 5
- **Archivos creados:** `frontend/src/utils/imageFallback.ts`, `frontend/src/services/auditService.ts`, `frontend/src/pages/AuditLogsPage.tsx`, `frontend/src/test/auditLogs.test.tsx`.
- **Archivos modificados:** `types/index.ts`, `services/api.ts`, `services/authService.ts`, `services/productService.ts`, `services/customerService.ts`, `services/orderService.ts` (incluyendo corrección `POST /orders/{id}/cancel`), `services/dashboardService.ts`, `services/baristaService.ts`, `context/AuthContext.tsx` (`hasPermission`), `components/layout/ProtectedRoute.tsx`, `components/layout/Sidebar.tsx`, `components/layout/Navbar.tsx`, `App.tsx`, `index.css`, `pages/CustomerStorePage.tsx`, `pages/CustomerCartPage.tsx`, `pages/CustomerOrdersPage.tsx`, `pages/CatalogPage.tsx`, `components/common/CartDrawer.tsx`, `components/common/StatCard.tsx`, `test/api.test.ts`, `test/auth.test.tsx`, `test/customerStore.test.tsx`, `test/catalog.test.tsx`.
- **Resultado de pruebas:** `npm test` con `7` suites y `24` pruebas aprobadas (`0` fallos); `npm run build` (`tsc -b && vite build`) exitoso en `2.74s`.

---

### Bloque 6 (`@MCPDev`): Adaptación `ApiResponse<T>`, Conocimiento del Negocio, Organigrama por Rol y Auditoría IA
- [x] Adaptar `servidor_service_mcp` y `cliente_service_mcp` a `ApiResponse<T>` / `PagedResponse<T>` y propagación de `X-Correlation-Id`
- [x] Implementar `consultar_info_negocio` con información pública estructurada
- [x] Implementar `consultar_estructura_organizacional` con filtrado estricto por rol (`CUSTOMER`, `BARISTA`, `ADMIN`)
- [x] Registrar ejecuciones críticas del agente hacia `/api/v1/audit-logs/ai-tool` con `traceId` y `riskScore`
- [x] Agregar y aprobar pruebas `pytest` del agente y filtrado por rol

#### Bitácora Bloque 6
- **Archivos creados:** `cliente_service_mcp/mcp_service/business_knowledge.py`, `cliente_service_mcp/tests/test_business_org_and_audit.py`, `servidor_service_mcp/src/main/java/com/sistemacafe/mcp/tools/BusinessOrganizationTools.java`, `servidor_service_mcp/src/test/java/com/sistemacafe/mcp/BusinessOrganizationToolsTest.java`.
- **Archivos modificados:** `cliente_service_mcp/mcp_service/api_client.py`, `cliente_service_mcp/mcp_service/client/mcp_client.py`, `cliente_service_mcp/mcp_service/client/client_app.py`, `cliente_service_mcp/mcp_service/client/chatbot_agent.py`, `cliente_service_mcp/mcp_service/client/gemini_service.py`, `servidor_service_mcp/src/main/java/com/sistemacafe/mcp/client/BackendApiClient.java`, `servidor_service_mcp/src/main/java/com/sistemacafe/mcp/controller/ToolRestController.java`, `servidor_service_mcp/src/main/java/com/sistemacafe/mcp/config/CorsConfig.java`, `servidor_service_mcp/src/main/java/com/sistemacafe/mcp/MainApplication.java`.
- **Resultado de pruebas:** `pytest cliente_service_mcp\tests` con `46` pruebas ejecutadas y `46` aprobadas (`0` fallos); `mvn -f servidor_service_mcp\pom.xml test` con `3` pruebas ejecutadas y `3` aprobadas (`0` fallos, `BUILD SUCCESS`).

---

### Bloque 7 (`@DevOps`): Estandarización de `.env`, Puertos y Documentación Técnica
- [x] Unificar puertos (`backend: 8088`, `frontend: 3000`, `cliente_service_mcp: 8000`, `servidor_service_mcp: 8001`) y corregir `PORT_MCP=7206` y menciones a `FastAPI` en `README.md` y `.env.example`
- [x] Crear/documentar `.env.example` en raíz, `backend/`, `frontend/`, `cliente_service_mcp/` y `servidor_service_mcp/`
- [x] Verificar `.gitignore` (`.env`, `guia-sustentacion-local.md`) y cero secretos hardcodeados

#### Bitácora Bloque 7
- **Archivos creados:** `backend/.env.example`, `frontend/.env.example`, `cliente_service_mcp/.env.example`.
- **Archivos modificados:** `.env.example`, `servidor_service_mcp/.env.example`, `docker-compose.yml`, `servidor_service_mcp/src/main/resources/application.properties`, `.gitignore`, `README.md`, `servidor_service_mcp/README.md`.
- **Resultado de verificación:** `docker compose config --quiet` aprobado (`DOCKER_COMPOSE_CONFIG_OK`); `git check-ignore` validado para `.env`, `backend/.env`, `frontend/.env`, `cliente_service_mcp/.env`, `servidor_service_mcp/.env` y `guia-sustentacion-local.md`; búsqueda en archivos versionados sin referencias activas a `7206` o `FastAPI`.

---

### Bloque 8 (`@DevOps` + Verificación Integral): Pruebas y Despliegue Docker
- [x] Ejecutar suites completas (`mvn test`, `npm test`, `npm run build`, `pytest`)
- [x] Levantar entorno completo con `docker compose up --build -d` y validar salud de contenedores
- [x] Validar en vivo en navegador: login, PBAC, órdenes, `GET /api/v1/audit-logs`, IA por rol y cards
- [x] Cerrar progreso al 100%, completar `guia-sustentacion-local.md` y hacer commit final

#### Bitácora Bloque 8
- **Archivos modificados:** `plan-correcciones-progreso.md` (cierre al 100% de Plazo 1).
- **Suites automatizadas:**
  - `mvn -f backend/pom.xml test`: `66` pruebas ejecutadas, `0` fallos (`BUILD SUCCESS`).
  - `mvn -f servidor_service_mcp/pom.xml test`: `3` pruebas ejecutadas, `0` fallos (`BUILD SUCCESS`).
  - `npm --prefix frontend test`: `7` suites, `24` pruebas aprobadas (`0` fallos).
  - `npm --prefix frontend run build`: `tsc -b && vite build` exitoso (`2222` módulos, `713ms`).
  - `pytest cliente_service_mcp/tests`: `46` pruebas aprobadas (`0` fallos).
- **Despliegue Docker Compose y Validación en Vivo (`http://localhost:3000` vía Playwright MCP):**
  - Los 6 contenedores (`coffee-postgres`, `coffee-redis`, `coffee-backend`, `coffee-mcp-server`, `coffee-mcp-client`, `coffee-frontend`) levantados con `docker compose up --build -d` en estado `healthy`.
  - Validado como `admin`: login (`POST /api/v1/auth/login` `[200]`), métricas del Dashboard, `/catalog` con SKUs visibles, `/orders`, `/chat` (`consultar_estructura_organizacional` mostrando organigrama completo y `consultar_info_negocio` mostrando sucursales y horarios) y `/audit-logs` (`GET /api/v1/audit-logs` `[200]` mostrando `AI_TOOL_EXECUTION`, `LOGIN_SUCCESS` y `ACCESS_DENIED` con `traceId` correlacionado `2681255cee03492a`).
  - Validado como cliente (`qa_cliente_b8`, `ROLE_CUSTOMER`): registro exitoso, ocultamiento de rutas administrativas, bloqueo PBAC en `/audit-logs` (*"Acceso Restringido... (AUDIT_READ)"*), 6 cards en `/store` con altura uniforme (`458px`), botones dentro de límites (`insideCard: true`), imágenes cargadas (`naturalWidth: 600`), cero códigos `SKU:` visibles, y `/chat` filtrando estrictamente la estructura organizacional sin exponer nombres ni cuentas internas.

