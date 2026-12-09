# Reporte de Despliegue Cloud ($0) y Optimización SEO / GEO — Sistema Café

**Responsable:** Juan Pablo Huertas Abarca  
**Proyecto:** Sistema Café Enterprise (`J7pultra/CafeteriaSistema`)  
**Fecha:** 09 de diciembre de 2026  

---

## 1. Arquitectura Cloud Implementada (Costo $0 / mes)

Para publicar el sistema completo sin costos de servidor ni tarjeta de crédito, se distribuyó la arquitectura multicapa entre proveedores con capa gratuita (*Free Tier*):

| Capa / Servicio | Proveedor | Nombre / Identificador | URL Pública / Conexión | Estado Verificado |
| :--- | :--- | :--- | :--- | :--- |
| **Base de Datos Relacional** | **Neon** (PostgreSQL 18, AWS São Paulo) | `my-first-project` (`neondb`) | `ep-gentle-mouse-b63psqd6.c-2.sa-east-1.aws.neon.tech` (SSL) | Activo y tablas creadas |
| **Caché y Memoria IA** | **Render Key Value** (Valkey/Redis, Oregon) | `coffee-redis` (`red-dcco63k0916s738e8am0`) | `redis://red-dcco63k0916s738e8am0:6379` (red interna) | Activo (`Free`, 25 MB) |
| **Backend Core (Spring Boot)** | **Render Web Service** (Docker, Oregon) | `coffee-backend` | `https://coffee-backend-nx9y.onrender.com` | **Deploy succeeded** (`HTTP 200`) |
| **Servidor MCP (Spring AI WebFlux)** | **Render Web Service** (Docker, Oregon) | `coffee-mcp-server` | `https://coffee-mcp-server-nf3q.onrender.com` | **Deploy succeeded** (`27` tools `UP`) |
| **Cliente / Orquestador IA (Python)** | **Render Web Service** (Docker, Oregon) | `coffee-mcp-client` | `https://coffee-mcp-client.onrender.com` | **Deploy succeeded** (`HTTP 200`) |
| **Frontend Web (React 19 + Vite)** | **Vercel** (Hobby Free Tier) | `cafeteria-sistema` (raíz `frontend`) | `https://cafeteria-sistema.vercel.app` | **Deployed to Production** (`HTTP 200`) |

---

## 2. Adaptaciones Técnicas Realizadas en el Repositorio

Commit publicado en `main`: **`3792a7a`** (`feat(deploy,seo): preparar puertos cloud, soporte VITE_MCP_BASE_URL, vercel.json y metadatos SEO/GEO Schema.org`).

### 2.1 Compatibilidad Cloud en Backend y MCP
* **`backend/src/main/resources/application.yml`**:
  * Se parametrizó `server.port: ${PORT:8080}` para enlazar dinámicamente el puerto asignado por Render.
  * Se ajustó el pool HikariCP (`maximum-pool-size: ${HIKARI_MAX_POOL_SIZE:10}`, `minimum-idle: ${HIKARI_MIN_IDLE:2}`) para operar dentro de los límites de conexiones de Neon Free.
  * Se parametrizó `spring.cache.type: ${SPRING_CACHE_TYPE:redis}` y soporte `spring.data.redis.ssl.enabled`.
* **`backend/src/main/resources/application-prod.yml`**:
  * Se corrigió la sección Redis a `spring.data.redis` (`host`, `port`, `password`, `ssl.enabled`) para compatibilidad con Spring Boot 3.
  * Se configuró JVM en Render con `-Xms128m -Xmx320m` para ajustarse al límite gratuito de 512 MB RAM.
* **`servidor_service_mcp/src/main/resources/application.properties`**:
  * Se actualizó `server.port=${PORT:${MCP_SERVER_PORT:${PORT_MCP:8001}}}` y `JAVA_TOOL_OPTIONS=-Xmx256m -Xms64m`.
* **`cliente_service_mcp`**:
  * Configurado con `STT_ENABLED=false` en Render Free para evitar la carga en memoria del modelo `faster-whisper` (~300–450 MB) y mantener el servicio estable por debajo de 512 MB RAM, manteniendo activas las respuestas Gemini, caché semántica Redis DB 2/3, Fast-Path y síntesis de voz `edge-tts`.

### 2.2 Conexión del Frontend en Vercel y SPA Routing
* **`frontend/src/services/chatService.ts`, `ttsService.ts` y `sttService.ts`**:
  * Se añadió soporte para la variable `VITE_MCP_BASE_URL` (manteniendo `/` por defecto en Docker/Nginx local y apuntando a `https://coffee-mcp-client.onrender.com` en Vercel).
* **`frontend/vercel.json`**:
  * Se configuraron reglas de `rewrites` para enrutamiento SPA de React Router sin afectar `robots.txt` ni `sitemap.xml`, junto con cabeceras de seguridad (`X-Frame-Options`, `X-Content-Type-Options`, `Referrer-Policy`, `Permissions-Policy`).

---

## 3. Estrategia SEO Local y GEO (Búsqueda por Horarios)

Para posicionar la plataforma web ante consultas como *"¿Dónde puedo comprar café a estas horas?"* en **Google**, **Bing** y motores generativos (**GEO**):

1. **Datos Estructurados Schema.org (`frontend/index.html`)**:
   * Se incrustó un bloque `<script type="application/ld+json">` de tipo `@type: "CafeOrCoffeeShop"` con:
     * Nombre comercial, descripción y categorías (`Café de especialidad`, `Bebidas calientes`, `Bebidas frías`, `Repostería`, `Desayunos`).
     * Ubicación (`Cuenca, Azuay, EC`).
     * **`openingHoursSpecification`** explícito para lunes a viernes (`07:00` – `22:00`) y fines de semana (`08:00` – `21:00`).
   * Se agregaron etiquetas `<meta name="description">`, `<meta name="keywords">`, `<meta name="robots" content="index, follow">` y OpenGraph (`og:title`, `og:description`, `og:locale`).
2. **Control de Rastreo (`frontend/public/robots.txt` y `sitemap.xml`)**:
   * `robots.txt` habilita la indexación del escaparate público (`/` y `/store`) y bloquea rutas administrativas privadas (`/dashboard`, `/audit-logs`, `/customers`, `/baristas`, `/orders`, `/catalog`).
   * `sitemap.xml` declara las URLs públicas prioritarias para envío directo a Search Console y Bing Webmaster Tools.

---

## 4. Pruebas de Verificación en Vivo Ejecutadas

Se verificó la comunicación extremo a extremo contra los servicios desplegados en Render y Neon:

| Prueba Ejecutada | Endpoint Evaluado | Resultado Observado |
| :--- | :--- | :--- |
| **Catálogo público Backend + Neon** | `GET https://coffee-backend-nx9y.onrender.com/api/v1/products` | `HTTP 200 OK` (`ApiResponse` activo) |
| **Autenticación JWT y PostgreSQL** | `POST https://coffee-backend-nx9y.onrender.com/api/v1/auth/login` | `HTTP 200 OK` (`success: true`, usuario `admin`) |
| **Salud Servidor MCP** | `GET https://coffee-mcp-server-nf3q.onrender.com/healthz` | `HTTP 200 OK` (`status: UP`, `toolCount: 27`) |
| **Salud y Discovery Cliente MCP** | `GET https://coffee-mcp-client.onrender.com/healthz` y `/api/tools` | `HTTP 200 OK` (`27` herramientas descubiertas) |
| **Flujo IA completo (Gemini + MCP)** | `POST https://coffee-mcp-client.onrender.com/api/chat` | `HTTP 200 OK` (respuesta con sucursales y horarios) |
| **Frontend Producción + SEO/GEO** | `GET https://cafeteria-sistema.vercel.app/`, `/robots.txt`, `/sitemap.xml` | `HTTP 200 OK` (`CafeOrCoffeeShop` JSON-LD y sitemap activos) |

---

## 5. Pasos Siguientes tras Completar el Deploy

1. **Indexación en Google y Bing:**
   * Registrar `https://cafeteria-sistema.vercel.app` en **Google Search Console** y **Bing Webmaster Tools**, y enviar `https://cafeteria-sistema.vercel.app/sitemap.xml` para indexación inmediata.
   * **Google Business Profile / Bing Places:** Si se vincula a un local comercial físico real, asociar la URL `https://cafeteria-sistema.vercel.app` en la ficha verificada; si se mantiene únicamente como entorno demostrativo sin local físico, conservar el posicionamiento orgánico vía Search Console + `Schema.org` sin crear ubicaciones ficticias en mapas.
2. **Evitar suspensión por inactividad en Render Free (opcional):** Configurar monitores gratuitos en **UptimeRobot** o **cron-job.org** cada 14 minutos hacia `/api/v1/products` (backend), `/healthz` (`coffee-mcp-server`) y `/healthz` (`coffee-mcp-client`) durante el horario de demostración.
