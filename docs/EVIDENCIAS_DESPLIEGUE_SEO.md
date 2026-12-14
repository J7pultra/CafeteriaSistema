# Evidencias de Despliegue, Monitoreo y SEO Local — Sistema Café (`CoffePlace`)

**Fecha de verificación:** 14 de diciembre de 2026  
**Responsable:** Juan Huertas (`@J7pultra`)  
**Repositorio:** [J7pultra/CafeteriaSistema](https://github.com/J7pultra/CafeteriaSistema)

---

## 1. URLs en Producción y Servicios Desplegados

| Componente | Plataforma | URL / Estado |
|---|---|---|
| **Frontend Web & Tienda** | Vercel | https://cafeteria-sistema.vercel.app/ |
| **Catálogo Público** | Vercel | https://cafeteria-sistema.vercel.app/store |
| **Backend API (Spring Boot 3.3.5 / Java 21)** | Render | https://coffee-backend-nx9y.onrender.com |
| **MCP Client (Agente IA & SSE)** | Render | https://coffee-mcp-client.onrender.com/healthz |
| **MCP Server (FastMCP / Python 3.12)** | Render | https://coffee-mcp-server-nf3q.onrender.com/healthz |
| **Sitemap XML** | Vercel | https://cafeteria-sistema.vercel.app/sitemap.xml |
| **Robots.txt** | Vercel | https://cafeteria-sistema.vercel.app/robots.txt |

---

## 2. Evidencia de Aplicación en Vivo (Frontend + Backend + Agente MCP)

### 2.1 Tienda Pública en Vercel (`https://cafeteria-sistema.vercel.app/store`)
Catálogo conectado al backend en Render mostrando productos reales con precio y stock desde PostgreSQL (Neon):

![Tienda en producción Vercel](evidencias/07-vercel-produccion-tienda.png)

### 2.2 Asistente IA (MCP Client + FastMCP) en Vivo
Prueba funcional en producción consultando inventario en tiempo real a través del cliente MCP (`coffee-mcp-client.onrender.com`) y servidor FastMCP (`coffee-mcp-server-nf3q.onrender.com`):

![Asistente IA consultando stock real en producción](evidencias/09-vercel-produccion-inicio.png)

---

## 3. Evidencia de Indexación y Datos Estructurados (Google & Bing)

### 3.1 Google Search Console — Inspección en Tiempo Real
Propiedad `https://cafeteria-sistema.vercel.app/` verificada mediante etiqueta `<meta name="google-site-verification" ...>` (`558abd9`). La prueba en tiempo real confirma **"La URL está disponible para Google"** y **"La página se puede indexar"** (14 dic 2026, 12:13):

![Google Search Console - URL disponible para Google](evidencias/01-google-search-console-disponible.png)

### 3.2 Google Search Console — Sitemap Enviado (`/sitemap.xml`)
Envío exitoso del mapa del sitio con estado **Correcto** y **3 páginas descubiertas** (`/`, `/store`, `/chat`):

![Google Search Console - Sitemap correcto](evidencias/08-google-search-console-sitemaps.png)

### 3.3 Prueba de Resultados Enriquecidos (Google Rich Results Test)
Validación de marcado Schema.org JSON-LD (`CafeOrCoffeeShop`, `MenuItem`, `FAQPage`) con elemento válido detectado para **`CoffePlace — Sistema Café`** (14 dic 2026, 11:45:48):

![Google Rich Results Test - Elemento válido](evidencias/02-google-rich-results-test.png)

### 3.4 Microsoft Bing Webmaster Tools — Sitemap
Sitio `https://cafeteria-sistema.vercel.app/` importado desde Google Search Console con `sitemap.xml` en estado **Success** y **3 URLs descubiertas** (12/14/2026):

![Bing Webmaster Tools - Sitemap Success](evidencias/03-bing-webmaster-tools-sitemap.png)

---

## 4. Evidencia de SEO Local (Google Business Profile & Bing Places)

### 4.1 Google Business Profile — `CoffePlace` (Cuenca, Ecuador)
Ficha de negocio visible en el paquete local / mapa de Google para Cuenca (`Antonio Vega Muñoz, 010101 Cuenca`), vinculada con el sitio web oficial `https://cafeteria-sistema.vercel.app/`:

![Google Search Local Pack - CoffePlace](evidencias/05-google-business-coffeplace.png)

### 4.2 Microsoft Bing Lugares para Empresas — `CafePlace`
Registro creado en Bing Places (`Vega Muñoz, Cuenca, Azuay 010101, Ecuador`, teléfono `0987454064`, web `https://cafeteria-sistema.vercel.app/`), actualmente en estado **Comprobación en curso** a la espera del PIN de verificación por correo:

![Bing Places - CafePlace en verificación](evidencias/06-bing-places-cafeplace.png)

---

## 5. Evidencia de Monitoreo Continuo (UptimeRobot)

Configuración de **3 monitores HTTP cada 5 minutos** para mitigar cold-starts en Render Free, mostrando los 3 servicios en estado **Up** (`0 Down`, `3 Up`):

- `coffee-backend-nx9y.onrender.com`
- `coffee-mcp-client.onrender.com/healthz`
- `coffee-mcp-server-nf3q.onrender.com/healthz`

![UptimeRobot - 3 monitores HTTP Up](evidencias/04-uptimerobot-monitores-up.png)

---

## 6. Trazabilidad de Commits Recientes (CI/CD en Verde)

| Commit | Fecha | Descripción |
|---|---|---|
| `aabaa8c` | 2026-12-14 | `docs: actualizar endpoint backend UptimeRobot (/swagger-ui/index.html)` |
| `8bd376b` | 2026-12-14 | `docs: completar Bing Webmaster Tools y UptimeRobot en PLAN_SEO_Y_DESPLIEGUE` |
| `69bea08` | 2026-12-14 | `docs: registrar verificación Search Console, Rich Results y modo background ceo.bat` |
| `558abd9` | 2026-12-14 | `chore(seo): agregar meta tag de verificación para Google Search Console` |
| `ae39aa6` | 2026-12-14 | `feat(seo): alinear datos locales CoffePlace (Cuenca), lazy-load de imágenes y tests de RouteSeo` |
| `777b14f` | 2026-12-14 | `docs: actualizar PLAN_SEO_Y_DESPLIEGUE con avance SEO/GEO y cronograma coherente` |
| `dde9f85` | 2026-12-14 | `feat(seo,geo): implementar RouteSeo dinámico, Schema.org MenuItem/FAQPage, horarios y Cache-Control` |
| `467072b` | 2026-12-10 | `fix(test): pass Uint8Array directly to Response mocks for Node/jsdom CI compatibility` |
