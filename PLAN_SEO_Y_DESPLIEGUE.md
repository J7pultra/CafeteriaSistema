# Planificación y Ejecución: Despliegue Cloud ($0) + SEO / GEO — Sistema Café

> **Documento de continuidad técnica (Handoff completo)**  
> Cualquier asistente o desarrollador que retome este archivo tiene el contexto completo del estado actual, arquitectura, URLs en producción, tareas completadas y pasos pendientes hasta la entrega del lunes **14 de diciembre de 2026**.

---

## 1. Arquitectura en Producción y URLs Reales (Costo $0 / mes)

| Componente | Plataforma | URL / Identificador | Estado |
| :--- | :--- | :--- | :---: |
| **Frontend SPA (React 19 + Vite)** | **Vercel** (`tws-e108`, raíz `frontend`) | `https://cafeteria-sistema.vercel.app/` | **En producción** |
| **Backend Core (Spring Boot 3.3.5)** | **Render** (`Docker`, raíz `backend`) | `https://coffee-backend-nx9y.onrender.com` | **En producción** |
| **Servidor MCP (Spring AI WebFlux)** | **Render** (`Docker`, raíz `servidor_service_mcp`) | `https://coffee-mcp-server-nf3q.onrender.com` | **En producción** |
| **Cliente / Agente IA (Python Starlette)** | **Render** (`Docker`, raíz `cliente_service_mcp`) | `https://coffee-mcp-client.onrender.com` | **En producción** |
| **Base de Datos PostgreSQL 18** | **Neon** (`AWS sa-east-1`, SSL) | `ep-gentle-mouse-b63psqd6.c-2.sa-east-1.aws.neon.tech/neondb` | **Activa** |
| **Caché Redis / Valkey** | **Render Key Value** (`Free`, Oregon) | `redis://red-dcco63k0916s738e8am0:6379` | **Activa** |
| **Repositorio GitHub** | **GitHub** (`main`) | `https://github.com/J7pultra/CafeteriaSistema` | **Sincronizado** |

---

## 2. Fase 1: Despliegue Gratuito, SEO Base y Diseño Responsivo — `[x] COMPLETADO`

- [x] **1.1 Adaptación de puertos y nube:**
  - `backend/src/main/resources/application.yml`: `server.port: ${PORT:8080}`, HikariCP ajustado para Neon Free (`maximum-pool-size: 10`), Redis SSL parametrizado.
  - `backend/src/main/resources/application-prod.yml`: configuración `spring.data.redis` compatible con Spring Boot 3.
  - `servidor_service_mcp/src/main/resources/application.properties`: `server.port=${PORT:${MCP_SERVER_PORT:${PORT_MCP:8001}}}`.
  - Render Web Services configurados con límites de RAM seguros (`-Xmx320m` en backend, `-Xmx256m` en MCP server, `STT_ENABLED=false` en MCP client para no cargar `faster-whisper` sobre 512 MB RAM).
- [x] **1.2 Conexión Frontend -> Render y Vercel SPA:**
  - `frontend/src/services/chatService.ts`, `ttsService.ts`, `sttService.ts`: soporte para `VITE_MCP_BASE_URL` (más `VITE_API_BASE_URL` en `api.ts`).
  - `frontend/vercel.json`: rewrites SPA sin bloquear `robots.txt` / `sitemap.xml` + cabeceras de seguridad (`Permissions-Policy: microphone=(self)`).
  - Commit **`3792a7a`** subido a `main`.
- [x] **1.3 SEO Técnico Base y Datos Estructurados iniciales:**
  - `frontend/index.html`: meta tags `description`, `keywords`, `robots`, OpenGraph (`og:title`, `og:description`, `og:locale`) y bloque JSON-LD `@type: "CafeOrCoffeeShop"` con `openingHoursSpecification` (Lun–Vie `07:00–22:00`, Sáb–Dom `08:00–21:00`).
  - `frontend/public/robots.txt`: permite `/` y `/store`; bloquea rutas privadas (`/dashboard`, `/audit-logs`, `/customers`, `/baristas`, `/orders`, `/catalog`).
  - `frontend/public/sitemap.xml`: indexa `https://cafeteria-sistema.vercel.app/` y `/store`.
- [x] **1.4 Corrección 100% Responsivo Móvil:**
  - `frontend/src/components/layout/Layout.tsx`, `Navbar.tsx`, `index.css` y vistas principales actualizadas con menú hamburguesa para invitados, drawer móvil, grillas adaptables y `overflow-x: hidden`.
  - Verificado en producción (`375×812`) con cero desbordamiento horizontal (`scrollWidth === 375`).
  - Commit **`d34e93f`** subido a `main` y desplegado en Vercel.
- [x] **1.5 Automatización de horas inversas (`ceo.bat`):**
  - Creados `PRACTICAS SCRIPT/plan_seo_despliegue.json`, `subir_cadencia.py` y `ceo.bat` para registrar las horas en CadencIA a medida que transcurre el tiempo real (o en vivo con `--live`).

---

## 3. Cronograma de Ejecución Pendiente hasta el Lunes 14/12

### Fase 2 (Miércoles 09/12 tarde): Cierre de Pruebas E2E en Producción
- [x] Despliegue en Vercel y verificación móvil (`375×812`).
- [x] Confirmar en navegador Brave pruebas E2E completas en `https://cafeteria-sistema.vercel.app/` (Admin crea `BEB-001` y `REP-001`, Cliente `cliente_e2e_01` compra `$10.92 USD` generando `#ORD-C44846CF`, MCP responde stock/precio real desde PostgreSQL + Render `track_order` verificado, Barista avanza `#ORD-C44846CF` hasta `ENTREGADO` con descuento real de inventario y RBAC sin crear/eliminar; además se amplió el timeout SSE/REST en `frontend/src/services/chatService.ts` a 45s/75s para tolerar cold starts de Render Free).
- [x] Ejecutar `ceo.bat` para completar el registro del miércoles 09/12 (`12:15–13:00`).

---

### Fase 3 (Jueves 10/12, 09:00 – 13:00): Corrección de Marca, CI/CD en Verde y Diseño SEO Técnico
- [x] **3.1 Corrección de marca (`Sistema Café`) y pipeline CI en verde:**
  - Commit `154911b`: reemplazo de nombre temporal por `Sistema Café` en `index.html` y documentación.
  - Commit `467072b`: corrección en `frontend/src/test/voiceAssistant.test.tsx` (`Uint8Array` en `Response` mocks) logrando 4/4 jobs en verde en GitHub Actions.
- [x] **3.2 Meta tags dinámicos, canonical y Schema.org enriquecido (implementado lunes 14/12 en `dde9f85`):**
  - Creado [RouteSeo.tsx](frontend/src/components/common/RouteSeo.tsx) y conectado en [App.tsx](frontend/src/App.tsx) para actualizar dinámicamente `document.title`, `description`, `og:*`, `robots` (`index, follow` vs `noindex, nofollow`) y `<link rel="canonical">`.
  - Enriquecido [index.html](frontend/index.html) con `CafeOrCoffeeShop` + `hasMenu` (`MenuItem` / `Offer`) + `geo` + `FAQPage` JSON-LD validado.
- [ ] **3.3 Monitoreo anti-suspensión en UptimeRobot (cuentas del usuario):**
  - Crear cuenta gratuita en **UptimeRobot** (`uptimerobot.com`) o **cron-job.org** y agregar 3 monitores HTTP cada **14 minutos**:
    1. `https://coffee-backend-nx9y.onrender.com/api/v1/products`
    2. `https://coffee-mcp-server-nf3q.onrender.com/healthz`
    3. `https://coffee-mcp-client.onrender.com/healthz`
- [ ] **3.4 Google Search Console y Bing Webmaster Tools (cuentas del usuario):**
  - Entrar a `https://search.google.com/search-console` -> propiedad **Prefijo de URL** `https://cafeteria-sistema.vercel.app/` -> añadir `<meta name="google-site-verification" ... />` en `frontend/index.html` -> commit/push y **Verificar**.
  - Enviar `https://cafeteria-sistema.vercel.app/sitemap.xml` e inspeccionar `/` y `/store`.
  - Importar sitio en `https://www.bing.com/webmasters` y enviar `sitemap.xml`.
- [ ] **3.5 Auditoría Lighthouse móvil (`>= 95` SEO).**

---

### Fase 4 (Viernes 11/12 en casa & Lunes 14/12 código): SEO Local, GEO, Horarios Visibles y Caché
- [x] **4.1 Contenido semántico y sección visible de Horarios / FAQ para GEO:**
  - Implementada sección visible de **Horarios de Atención, Ubicación y Preguntas Frecuentes** en [CustomerStorePage.tsx](frontend/src/pages/CustomerStorePage.tsx) + `FAQPage` JSON-LD (`dde9f85`).
- [x] **4.2 Políticas `Cache-Control` y rastreo:**
  - Configuradas cabeceras `Cache-Control` por tipo de archivo en [vercel.json](frontend/vercel.json), `Sitemap:` absoluto en [robots.txt](frontend/public/robots.txt) y `/chat` en [sitemap.xml](frontend/public/sitemap.xml) (`dde9f85`).
- [ ] **4.3 Validación de Rich Results y Google Business Profile / Bing Places:**
  - Probar `https://cafeteria-sistema.vercel.app/` en **Google Rich Results Test** (`search.google.com/test/rich-results`) y **Schema Markup Validator** (`validator.schema.org`).
  - **Nota operativa:** Google Business Profile y Bing Places exigen verificación física de negocio; si no hay local físico, documentar ficha preparada y basar el posicionamiento en Search Console + Bing Webmaster + `Schema.org`.

---

### Fase 5 (Lunes 14/12 cierre hasta 13:00): Verificación Final
- [ ] Comprobar que Render, Neon, Redis y Vercel responden `200 OK` y completar Search Console / Bing / UptimeRobot (`11:30–12:30`).
- [ ] Ejecutar `ceo.bat` a partir de las `13:00` para cerrar los bloques restantes del lunes y actualizar `Registro_horas.xlsx` / `Registro_de_actividades.docx`.
