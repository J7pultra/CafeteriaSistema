# CafeteriaHuertas (Sistema Café) — Plataforma Empresarial Full-Stack con IA y Arquitectura MCP

Plataforma integral de comercio electrónico, gestión de baristas, inventario y trazabilidad operativa para **CafeteriaHuertas** (cafetería de especialidad en Antonio Vega Muñoz, Cuenca, Ecuador). Integra arquitectura limpia en Spring Boot, autorización granular basada en permisos (**PBAC**), bitácora de auditoría inmutable, interfaz web en React y un asistente conversacional conectado mediante **Model Context Protocol (MCP)**.

- **Sitio web oficial (`CafeteriaHuertas`):** [https://cafeteriahuertas.vercel.app/](https://cafeteriahuertas.vercel.app/)
- **Catálogo y pedidos en línea:** [https://cafeteriahuertas.vercel.app/store](https://cafeteriahuertas.vercel.app/store)
- **Asistente Virtual / Sommelier IA:** [https://cafeteriahuertas.vercel.app/chat](https://cafeteriahuertas.vercel.app/chat)
- **Documentación SEO y GEO:** [docs/DOCUMENTACION_COMPLETA_SEO_GEO.md](docs/DOCUMENTACION_COMPLETA_SEO_GEO.md)

---

## Arquitectura del Sistema

```mermaid
flowchart TD
    subgraph ClientLayer["Frontend Web (coffee-frontend)"]
        UI["React 19 + TypeScript + Vite<br/>Nginx en puerto 3000"]
        Dispatcher["SommelierActionDispatcher<br/>TYPE_AND_SEARCH • HIGHLIGHT • NAVIGATE"]
        Highlighter["SommelierHighlighter<br/>Spotlight y guías visuales"]
        UI --> Dispatcher
        UI --> Highlighter
    end

    subgraph MCPClientLayer["Orquestación e IA (coffee-mcp-client)"]
        Starlette["Python 3.12 + Starlette + Uvicorn (Puerto 8000)<br/>POST /api/chat • GET /api/tools • GET /healthz"]
        SecurityShield["PromptShield, RateLimiter y DataSanitizer (DLP)<br/>Verificación JWT + X-Correlation-Id"]
        AgentLoop["Gemini Agentic Loop & Fallback Determinista<br/>Info negocio + organigrama por rol + auditoría IA"]
        RedisMemory["Redis DB 0/1<br/>Memoria conversacional y 2FA TTL 60s"]

        Starlette --> SecurityShield
        SecurityShield --> AgentLoop
        AgentLoop <--> RedisMemory
    end

    subgraph MCPServerLayer["Servidor de Herramientas MCP (coffee-mcp-server)"]
        SpringAI["Java 17 + Spring Boot 3.4.5 + Spring AI MCP (Puerto 8001)<br/>SSE (/mcp/sse) + Puente HTTP (/api/tools/call)"]
        DomainTools["Catalog, Inventory, Order, CustomerLoyalty,<br/>BaristaExtraction & BusinessOrganization Tools (27)"]

        SpringAI --> DomainTools
    end

    subgraph BackendLayer["Núcleo Transaccional (coffee-backend)"]
        SpringREST["Java 17 + Spring Boot 3.3.5 REST API (Puerto 8088)<br/>ApiResponse<T> • PagedResponse<T> • CorrelationIdFilter"]
        PBAC["Seguridad PBAC (23 Permisos Granulares)<br/>Escalable a +40 roles en PostgreSQL"]
        Audit["Auditoría Inmutable (AuditLog + AOP + Eventos Seguridad)<br/>GET /api/v1/audit-logs • POST /api/v1/audit-logs/ai-tool"]

        SpringREST --> PBAC
        SpringREST --> Audit
    end

    subgraph DataLayer["Persistencia y Caché"]
        Postgres[("PostgreSQL 16 (Puerto 5432)<br/>Catálogo, Órdenes, Permisos, AuditLogs")]
        RedisCache[("Redis 7.2 (Puerto 6379)<br/>Caché Dashboard y Sesiones")]
    end

    UI -- "POST /api/chat (Bearer JWT + X-Correlation-Id)" --> Starlette
    UI -- "API REST /api/v1 (Bearer JWT + X-Correlation-Id)" --> SpringREST
    AgentLoop -- "Tools MCP + X-Correlation-Id" --> SpringAI
    AgentLoop -- "Auditoría IA + Baristas + Catálogo" --> SpringREST
    SpringAI -- "HTTP Client + ApiResponse<T>" --> SpringREST
    SpringREST --> Postgres
    SpringREST --> RedisCache
```

---

## Características Clave

### 1. Arquitectura Clean Code, PBAC y Auditoría Inmutable (`backend`)
- **Respuestas Estandarizadas:** Todos los controladores retornan `ApiResponse<T>` / `PagedResponse<T>` junto con `traceId` sincronizado mediante `CorrelationIdFilter` (header `X-Correlation-Id` y SLF4J `MDC`).
- **Manejo Centralizado de Excepciones:** Excepciones de dominio tipadas con `errorCode` (`InsufficientStockException`, `InvalidOrderTransitionException`, `DuplicateResourceException`, etc.) y `ErrorResponse` seguro sin exposición de stacktraces en errores `500`.
- **Autorización PBAC (`permissions` + `roles_permissions`):** Control de acceso desacoplado de nombres de rol quemados mediante 23 permisos granulares en `Permission` y `@PreAuthorize("hasAuthority(...)")`.
- **Trazabilidad Completa (`audit_logs`):** Registro inmutable en transacción independiente (`REQUIRES_NEW`) vía AOP (`@Audited`), eventos de seguridad (`LOGIN_SUCCESS`, `LOGIN_FAILURE`, `ACCESS_DENIED`) y ejecuciones de IA (`AI_TOOL_EXECUTION`).

### 2. Agente IA y MCP (`cliente_service_mcp` + `servidor_service_mcp`)
- **Gateway Python Starlette + Uvicorn (Puerto `8000`):** Valida identidad desde JWT, protege con `PromptShield` + `RateLimiter` + `DataSanitizer`, propaga `X-Correlation-Id` y audita eventos críticos hacia `POST /api/v1/audit-logs/ai-tool`.
- **Servidor MCP Spring AI WebFlux (Puerto `8001`):** Expone 27 herramientas por transporte SSE (`/mcp/sse`) y puente HTTP (`/api/tools/call`).
- **Conocimiento Público y Organigrama por Rol:** `consultar_info_negocio` entrega horarios, sucursales, métodos de pago, políticas y programa de lealtad; `consultar_estructura_organizacional` filtra estrictamente la respuesta según `CUSTOMER`, `BARISTA` o `ADMIN`.

### 3. Frontend Web Empresarial (`frontend`)
- Implementado en **React 19 + TypeScript + Vite** servido con **Nginx** en el puerto `3000` (`5173` en desarrollo local con `npm run dev`).
- Adaptación completa a `ApiResponse<T>`, `PagedResponse<T>`, manejo de `ErrorResponse` con `traceId` y generación automática de `X-Correlation-Id`.
- Visor de Auditoría (`/audit-logs`) protegido por capacidad `AUDIT_READ` (`hasPermission`).

---

## Stack Tecnológico

| Capa | Contenedor / Servicio | Tecnologías Clave | Puerto |
| :--- | :--- | :--- | :---: |
| **Frontend** | `coffee-frontend` | React 19, TypeScript, Vite, Nginx Alpine | `3000` (`5173` dev) |
| **Orquestador MCP** | `coffee-mcp-client` | Python 3.12, Starlette, Uvicorn, Google Gemini API, Redis, PyJWT | `8000` |
| **Servidor MCP** | `coffee-mcp-server` | Java 17, Spring Boot 3.4.5, Spring AI MCP WebFlux (SSE / HTTP) | `8001` |
| **Backend Core** | `coffee-backend` | Java 17, Spring Boot 3.3.5, Spring Security (PBAC), Spring Data JPA | `8088` (`8080` interno) |
| **Base de Datos** | `coffee-postgres` | PostgreSQL 16 Alpine | `5432` |
| **Caché y 2FA** | `coffee-redis` | Redis 7.2 Alpine | `6379` |

---

## Variables de Entorno y Despliegue con Docker Compose

### 1. Plantillas `.env.example`
El proyecto provee plantillas documentadas sin secretos reales:
- Raíz (orquestación Compose): [.env.example](.env.example)
- Backend Spring Boot: [backend/.env.example](backend/.env.example)
- Frontend Vite/Nginx: [frontend/.env.example](frontend/.env.example)
- Cliente MCP Starlette: [cliente_service_mcp/.env.example](cliente_service_mcp/.env.example)
- Servidor MCP Spring AI: [servidor_service_mcp/.env.example](servidor_service_mcp/.env.example)

> Los archivos `.env` locales y la guía local de sustentación están excluidos del control de versiones en `.gitignore`.

### 2. Configuración Inicial
```bash
cp .env.example .env
```
Completa `GEMINI_API_KEY`, `JWT_SECRET` (mínimo 64 caracteres hexadecimales), `POSTGRES_PASSWORD` y `ADMIN_PASSWORD` en `.env`.

### 3. Construcción y Verificación
```bash
docker compose up --build -d
docker compose ps
```

| Servicio | Endpoint de Verificación | Descripción |
| :--- | :--- | :--- |
| **Frontend Web** | `http://localhost:3000` | Aplicación React + Nginx proxy `/api` |
| **Backend API REST** | `http://localhost:8088/swagger-ui.html` | Documentación OpenAPI / Swagger |
| **Cliente MCP (Starlette)** | `http://localhost:8000/healthz` / `http://localhost:8000/api/tools` | Salud del agente y catálogo de herramientas |
| **Servidor MCP (Spring AI)** | `http://localhost:8001/healthz` / `http://localhost:8001/mcp/sse` | Estado HTTP y stream SSE MCP |

---

## Pruebas Automatizadas por Módulo

```bash
# Backend Spring Boot
mvn -f backend/pom.xml test

# Servidor MCP Spring AI
mvn -f servidor_service_mcp/pom.xml test

# Cliente MCP Python (Starlette + Agente)
pytest cliente_service_mcp/tests

# Frontend React
npm --prefix frontend test
npm --prefix frontend run build
```
