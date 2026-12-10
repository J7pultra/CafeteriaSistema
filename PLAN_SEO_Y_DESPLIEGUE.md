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
- [ ] Ejecutar `ceo.bat` a partir de las 13:00 para completar el registro de hoy (`12:15–13:00`).

---

### Fase 3 (Jueves 10/12, 09:00 – 13:00): Uptime, SEO Técnico Avanzado y Search Console
- [ ] **3.1 Monitoreo anti-suspensión (09:00–09:30):**
  - Crear cuenta gratuita en **UptimeRobot** (`uptimerobot.com`) o **cron-job.org**.
  - Agregar 3 monitores HTTP cada **14 minutos**:
    1. `https://coffee-backend-nx9y.onrender.com/api/v1/products`
    2. `https://coffee-mcp-server-nf3q.onrender.com/healthz`
    3. `https://coffee-mcp-client.onrender.com/healthz`
- [ ] **3.2 Meta tags dinámicos, canonical y Schema.org enriquecido (09:30–10:30):**
  - En `frontend/index.html`: agregar `<link rel="canonical" href="https://cafeteria-sistema.vercel.app/" />` y ampliar `CafeOrCoffeeShop` con `url`, `hasMenu` (`MenuSection` / `MenuItem` con bebidas calientes, frías, desayunos y repostería) y coordenadas de Cuenca (`geo: GeoCoordinates`).
  - En `frontend/src/App.tsx` o hook `useDocumentHead`: actualizar `document.title` dinámicamente según la ruta (`/store`, `/chat`, `/login`).
- [ ] **3.3 Google Search Console (10:30–11:30):**
  - Entrar a `https://search.google.com/search-console` con cuenta Google.
  - Agregar propiedad por **Prefijo de URL**: `https://cafeteria-sistema.vercel.app/`.
  - Elegir verificación por **Etiqueta HTML (`<meta name="google-site-verification" content="..." />`)**, agregarla en `frontend/index.html`, hacer commit/push para que Vercel la publique y pulsar **Verificar**.
  - Ir a **Sitemaps** -> enviar `sitemap.xml`.
  - Usar **Inspección de URL** en `/` y `/store` -> **Solicitar indexación**.
- [ ] **3.4 Bing Webmaster Tools (11:30–12:00):**
  - Entrar a `https://www.bing.com/webmasters`.
  - Importar sitio directamente desde Google Search Console (opción nativa en 1 clic) o verificar con etiqueta HTML y enviar `https://cafeteria-sistema.vercel.app/sitemap.xml`.
- [ ] **3.5 Auditoría Lighthouse + Commit del día (12:00–13:00):**
  - Ejecutar Chrome DevTools -> **Lighthouse (Móvil)** sobre `https://cafeteria-sistema.vercel.app/` buscando puntaje SEO >= 95.
  - Hacer `git commit` y `git push` real de los cambios del jueves (ej. meta verification + canonical + MenuItem Schema.org).
  - Ejecutar `ceo.bat` al cierre de jornada para subir las 4 horas del jueves a CadencIA.

---

### Fase 4 (Viernes 11/12, 09:00 – 13:00): SEO Local, GEO, Horarios Visibles y Google Business / Bing Places
- [ ] **4.1 Contenido semántico y sección visible de Horarios / FAQ para GEO (09:00–10:00):**
  - En `frontend/src/pages/CustomerStorePage.tsx` (pie o banner discreto): mostrar explícitamente dirección referencial (Cuenca, Ecuador), horarios de atención (`Lunes a Viernes 07:00 - 22:00`, `Sábados y Domingos 08:00 - 21:00`) y preguntas frecuentes orientadas a intención local (*"¿Dónde puedo comprar café a estas horas en Cuenca?"*).
  - Agregar bloque JSON-LD `FAQPage` en `frontend/index.html` respondiendo horarios de apertura, entrega/retiro y categorías disponibles.
- [ ] **4.2 Validación de Rich Results (10:00–10:30):**
  - Probar `https://cafeteria-sistema.vercel.app/` en **Google Rich Results Test** (`search.google.com/test/rich-results`) y **Schema Markup Validator** (`validator.schema.org`) verificando 0 errores.
- [ ] **4.3 Google Business Profile & Bing Places (10:30–11:30):**
  - **Nota operativa importante:** Google Business Profile y Bing Places exigen verificación física de negocio (video del local/fachada o teléfono real).
    - *Si el jefe/empresa facilita dirección real del local Sistema Café:* registrar ficha con categoría `Cafetería`, horarios exactos y sitio web `https://cafeteria-sistema.vercel.app/`.
    - *Si es proyecto demo sin local físico:* **NO crear ficha falsa** (Google la suspende); documentar ficha preparada y basar el posicionamiento en Search Console + Bing Webmaster + `Schema.org` (`CafeOrCoffeeShop` + `FAQPage`).
- [ ] **4.4 Core Web Vitals y cobertura de indexación (11:30–12:30):**
  - Revisar en `vercel.json` cabeceras `Cache-Control` para `/favicon.svg` y `/icons.svg`.
  - Verificar en Search Console y Bing Webmaster el estado de cobertura (0 errores 404).
- [ ] **4.5 Commit semanal en GitHub y actualización de horas (12:30–13:00):**
  - Hacer `git commit` y `git push` real de las mejoras del viernes.
  - Ejecutar `ceo.bat` para subir las 4 horas del viernes a CadencIA y regenerar Excel/Word.

---

### Fase 5 (Lunes 14/12, 09:00 – 13:00): Verificación Final y Entrega al Supervisor Bryam
- [ ] Comprobar que los 3 servicios de Render, Neon, Redis y Vercel responden `200 OK`.
- [ ] Capturar estado de indexación en Google Search Console y Bing Webmaster Tools + resultado de Rich Results Test.
- [ ] Demostración en vivo al supervisor Bryam (PC y celular).
- [ ] Ejecutar `ceo.bat` al cierre del lunes para completar las horas y generar el documento oficial `Registro_de_actividades.docx`.
