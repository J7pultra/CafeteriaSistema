# Documentación Completa: SEO, GEO, Indexación y Visibilidad Local — `CafeteriaHuertas`

**Proyecto:** Sistema Café / CafeteriaHuertas (`J7pultra/CafeteriaSistema`)  
**URL Principal en Producción:** `https://cafeteriahuertas.vercel.app/` *(alias anterior activo: `https://cafeteria-sistema.vercel.app/`)*  
**Responsable:** Juan Pablo Huertas Abarca  
**Fecha de actualización:** 16 de diciembre de 2026  

---

## 1. Objetivo y Evolución Verificada

El objetivo fue posicionar la aplicación web en buscadores tradicionales (**Google**, **Bing**), mapas locales (**Google Business Profile**, **Bing Places**) y motores generativos (**GEO / Google AI Overviews**) sin costo de infraestructura (`$0/mes`).

### Hallazgo del `15 dic 2026` y migración de marca (`CoffePlace` → `CafeteriaHuertas`)
1. Con la marca inicial `CoffePlace` en `cafeteria-sistema.vercel.app`, las pruebas sin personalización (`pws=0`) demostraron que Google autocorregía `CoffePlace` a **`Coffee Place`**, mostrando directorios antiguos (`Worldorgs`, `Tripadvisor`) en otras computadoras y ocultando el sitio web salvo al forzar *"Buscar, en cambio, CoffePlace"* (donde sí salía `#1` y en *Visión general creada por IA*, evidencia `11`).
2. Para eliminar la colisión con el término genérico *"Coffee Place"*, el **`15 dic 2026`** se unificó toda la identidad, el código frontend, Vercel, Google Business Profile, Search Console y Bing Webmaster Tools bajo la marca propia **`CafeteriaHuertas`** y el dominio **`https://cafeteriahuertas.vercel.app/`**.
3. Minutos después del cambio, al buscar `CafeteriaHuertas` sin personalización (`pws=0`), la **Visión general creada por IA** de Google ya muestra la ficha de **`CafeteriaHuertas`** en primer lugar con dirección, horarios, oferta y botones de **Llamar / Cómo llegar / Sitio web** (`evidencias/12-google-ai-overview-cafeteriahuertas.png`). El dominio `https://cafeteriahuertas.vercel.app/` quedó recién descubierto en Search Console y está a la espera de completar su primera indexación web orgánica.

---

## 2. Plataformas y Páginas Externas Utilizadas (Qué se hizo y Cómo)

| Plataforma / Página | URL de la Plataforma | Qué se hizo exactamente | Cómo se implementó y resultado |
|---|---|---|---|
| **Vercel** *(Hobby Free Tier)* | `vercel.com` (`https://cafeteriahuertas.vercel.app/`) | Despliegue continuo del frontend SPA (`React 19 + Vite`, raíz `frontend`) y dominio principal de marca. | Conectado a `main` de GitHub (`tws-e108/cafeteria-sistema`) con ambos dominios activos (`cafeteriahuertas.vercel.app` + `cafeteria-sistema.vercel.app`), apuntando `canonical` a `https://cafeteriahuertas.vercel.app/`. |
| **Render** *(Free Tier Docker)* + **Neon** + **Key Value** | `render.com`, `neon.tech` | Hosting gratuito para `coffee-backend` (Spring Boot), `coffee-mcp-server` (Spring AI), `coffee-mcp-client` (Python Starlette), PostgreSQL 18 (Neon) y Redis/Valkey. | CORS global abierto (`*`) en `SecurityConfig.java`, límites de RAM (`-Xmx320m` / `-Xmx256m`, `STT_ENABLED=false`), pool HikariCP para Neon y timeouts SSE ampliados (`45s`/`75s`). |
| **Google Search Console** | `search.google.com/search-console` | Verificación de `cafeteria-sistema.vercel.app` y de la nueva propiedad **`https://cafeteriahuertas.vercel.app/`** + envío de sitemaps. | Verificada automáticamente con `<meta name="google-site-verification" ...>` (`7ec07ad`). Enviado `/sitemap.xml` en `cafeteriahuertas.vercel.app` (**Correcto**, **3** páginas descubiertas; estado inicial: *"Descubierta: actualmente sin indexar"*). *(Nota: el `15 dic 2026` se alcanzó la cuota diaria de `"Solicitar indexación"` manual).* |
| **Google Rich Results Test** | `search.google.com/test/rich-results` | Auditoría oficial de datos estructurados JSON-LD en producción. | Analizada `https://cafeteriahuertas.vercel.app/` (`15 dic 2026, 12:40:54`), validando **2 elementos válidos**: `Empresas locales` (`CafeteriaHuertas`) + `Organización`. |
| **Google Business Profile** | `google.com/local/business/18105685188534974513` | Actualización completa de la ficha local a **`CafeteriaHuertas`** (`Vega Muñoz, 010101 Cuenca`). | Aprobados y publicados en vivo: nombre **`CafeteriaHuertas`**, descripción completa, teléfono `098 745 4064`, sitio web `https://cafeteriahuertas.vercel.app/`, vínculo del menú `/store`, horarios (L–V `07:00–22:00`, S–D `08:00–21:00`) y menú de 3 productos (`Cappuccino Tradicional $3.50`, `Espresso Doble de Especialidad $2.75`, `Croissant Artesanal $2.75`). |
| **Microsoft Bing Webmaster Tools** | `bing.com/webmasters` | Alta, verificación y envío rápido de URLs para **`https://cafeteriahuertas.vercel.app/`** (Bing y Copilot). | Propiedad verificada el `15 dic 2026` mediante `<meta name="msvalidate.01" content="7E330EF23C5D7C28BD222057E59A771A" />`. Enviado `https://cafeteriahuertas.vercel.app/sitemap.xml` (**Success**) y enviadas las **3 URLs** (`/`, `/store`, `/chat`) en *URL Submission*. |
| **Microsoft Bing Places** | `bing.com/forbusiness` | Creación de ficha local para resultados y mapas de Microsoft/Bing. | Registrada inicialmente como `CafePlace` (`Vega Muñoz, Cuenca`, `0987454064`). Permanece bloqueada en **`Comprobación en curso`** a la espera del PIN de verificación antes de permitir renombrar a `CafeteriaHuertas`. |
| **UptimeRobot** | `dashboard.uptimerobot.com/monitors` | Mitigación de reposo (*cold start*) en Render Free cada 5 minutos. | Creados **3 monitores HTTP** cada 5 min (`coffee-backend-nx9y.onrender.com`, `coffee-mcp-client.onrender.com/healthz`, `coffee-mcp-server-nf3q.onrender.com/healthz`). Verificados **`3 Up` / `0 Down` / `0 Paused`**. |
| **GitHub + GitHub Actions** | `github.com/J7pultra/CafeteriaSistema` | Control de versiones, disparo de deploys y pipeline CI. | Corrección de tests en Linux/Node (`467072b`) + tests de `RouteSeo` (`ae39aa6`) dejando 4/4 jobs en verde en CI/CD. |

---

## 3. Cambios Técnicos Implementados en el Código (Cómo se hizo por dentro)

### 3.1 Metadatos base, Verificación y Datos Estructurados (`frontend/index.html`)
1. **Idioma y verificación:** `<html lang="es">`, `<meta name="google-site-verification" content="Z80IyjKjgMmzu1jyzb3RcQf3YZ-WSINSLlRrzSJvceo" />` (Google Search Console) y `<meta name="msvalidate.01" content="7E330EF23C5D7C28BD222057E59A771A" />` (Bing Webmaster Tools).
2. **Identidad unificada (`CafeteriaHuertas`):** Marca unificada en toda la UI (`Layout.tsx`, `Sidebar.tsx`, `LoginPage.tsx`, `ChatPage.tsx`, `FloatingChatWidget.tsx`, `CustomerStorePage.tsx`) y metadatos (`title`, `canonical="https://cafeteriahuertas.vercel.app/"`, `description`, `keywords`, `robots="index, follow"`, OpenGraph `es_EC`).
3. **HTML semántico inicial en `<div id="root">`:** Resumen legible por rastreadores sin esperar a la API de Render (`<h1>CafeteriaHuertas...</h1>`, oferta de productos, precios, horarios, dirección, teléfono y enlaces a `/store` y `/chat`), reemplazado al montar React 19.
4. **JSON-LD `CafeOrCoffeeShop`:**
   - Nombre comercial (`CafeteriaHuertas`, `alternateName`: `["Cafetería Huertas", "CafeteriaHuertas Cuenca"]`), teléfono `+593987454064`, rango de precios (`$$`), métodos de pago y especialidades (`servesCuisine`).
   - Ubicación (`PostalAddress` en `Antonio Vega Muñoz, 010101 Cuenca, Azuay, EC`), coordenadas (`-2.9001285`, `-79.0058965`) y `hasMap`.
   - Horarios estructurados (`openingHoursSpecification`: Lun–Vie `07:00–22:00`, Sáb–Dom `08:00–21:00`).
   - Catálogo estructurado (`hasMenu` → `MenuSection` → `MenuItem` con `Offer` en `USD` para `Cappuccino Tradicional`, `Espresso Doble de Especialidad` y `Croissant Artesanal`).
5. **JSON-LD `FAQPage` (orientado a GEO):**
   - Preguntas y respuestas directas para **`CafeteriaHuertas`**: *"¿Qué vende CafeteriaHuertas en Cuenca?"*, horario de atención, catálogo online (`/store`), asistente (`/chat`) y métodos de pago.

### 3.2 SEO Dinámico por Ruta para SPA (`RouteSeo.tsx` + `App.tsx`)
En una aplicación *Single Page Application* (React Router), todas las rutas comparten inicialmente el mismo `index.html`. Para evitar títulos y etiquetas duplicadas:
- Se creó [RouteSeo.tsx](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/src/components/common/RouteSeo.tsx) con `SITE_ORIGIN = 'https://cafeteriahuertas.vercel.app'` y se montó dentro de `App.tsx`.
- Usando `useLocation().pathname`, actualiza en tiempo real `<title>`, `<meta name="description">`, `og:title`, `og:description`, `og:url`, `<link rel="canonical">` y `<meta name="robots">`:
  - **Rutas públicas indexables (`index, follow`):** `/`, `/store`, `/chat` (con títulos y descripciones propios de `CafeteriaHuertas`).
  - **Rutas transaccionales o privadas (`noindex, nofollow`):** `/login`, `/carritocliente`, `/my-orders` y cualquier ruta administrativa (`/dashboard`, `/orders`, `/catalog`, etc.).

### 3.3 Rastreo e Indexación (`robots.txt`, `sitemap.xml` y `vercel.json`)
- **[robots.txt](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/public/robots.txt):** Permite rastrear el sitio público (`Allow: /`), bloquea paneles internos (`/dashboard`, `/audit-logs`, `/customers`, `/baristas`, `/orders`, `/catalog`) y apunta explícitamente a `Sitemap: https://cafeteriahuertas.vercel.app/sitemap.xml`.
- **[sitemap.xml](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/public/sitemap.xml):** Declara las **3 URLs públicas** bajo `https://cafeteriahuertas.vercel.app/` (`/`, `/store`, `/chat`) con frecuencia y prioridad.
- **[vercel.json](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/vercel.json):**
  - Excluye `robots.txt`, `sitemap.xml`, `favicon.svg`, `icons.svg` y `assets/` de la regla rewrite hacia `/index.html`, garantizando que Googlebot/Bingbot reciban `text/plain` y `application/xml` reales (`HTTP 200`) y no HTML.
  - Agrega políticas `Cache-Control` (`max-age=31536000, immutable` en `/assets/`, `86400` en SVG y `3600` en `sitemap.xml`/`robots.txt`) y cabeceras de seguridad (`X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy`, `Permissions-Policy`).

### 3.4 Contenido Semántico Visible, Rendimiento Móvil y Pruebas
- **[CustomerStorePage.tsx](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/src/pages/CustomerStorePage.tsx):** Sección visible con **Horarios de Atención, Ubicación (`CafeteriaHuertas · Antonio Vega Muñoz, 010101 Cuenca, Ecuador`) y Preguntas Frecuentes** (incluyendo *"¿Qué vende CafeteriaHuertas en Cuenca?"*) coherente con el JSON-LD, además de carga diferida de imágenes (`loading="lazy"`, `decoding="async"`).
- **Diseño 100% Responsivo (`d34e93f`):** Corrección de menú móvil, grillas y modales para eliminar desbordamientos horizontales en `375×812` (`scrollWidth === 375`), condición clave para la indexación *mobile-first* de Google.
- **Tolerancia a *cold starts* (`f074a38`):** Timeouts SSE/REST aumentados a `45s`/`75s` en `chatService.ts`.
- **Tests automatizados ([routeSeo.test.tsx](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/src/test/routeSeo.test.tsx), [auth.test.tsx](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/src/test/auth.test.tsx)):** Pruebas con Vitest (`40/40` tests pasando) verificando `CafeteriaHuertas`, `index, follow` + `canonical` en `/store` y `noindex, nofollow` en `/dashboard`.

---

## 4. Trazabilidad Exacta de Commits (SEO, Despliegue y Evidencias)

| Commit | Fecha | Qué aportó |
|---|---|---|
| `3792a7a` | 2026-12-09 | Adaptación cloud Render/Vercel, `vercel.json`, `robots.txt`, `sitemap.xml` y JSON-LD base |
| `b09fa3f` | 2026-12-09 | Reporte inicial de despliegue gratuito `$0` y estrategia SEO/GEO |
| `d34e93f` | 2026-12-09 | Frontend 100% responsivo móvil (*mobile-first* sin desbordamiento) |
| `f074a38` | 2026-12-09 | Timeouts SSE/REST extendidos para cold starts en producción y validación E2E |
| `154911b` | 2026-12-10 | Unificación de marca a `Sistema Café` en `index.html` y documentación |
| `467072b` | 2026-12-10 | Corrección de tests de voz para dejar GitHub Actions CI en verde |
| `dde9f85` | 2026-12-14 | `RouteSeo.tsx`, JSON-LD `MenuItem` + `FAQPage`, sección visible horarios/FAQ y `Cache-Control` |
| `777b14f` | 2026-12-14 | Actualización de `PLAN_SEO_Y_DESPLIEGUE.md` |
| `ae39aa6` | 2026-12-14 | Alineación local `CoffePlace (Cuenca)`, `loading="lazy"` en tienda y tests `routeSeo.test.tsx` |
| `558abd9` | 2026-12-14 | Meta tag `<meta name="google-site-verification">` para Google Search Console |
| `69bea08` | 2026-12-14 | Registro de verificación Search Console y Rich Results Test en el plan |
| `8bd376b` | 2026-12-14 | Registro de Bing Webmaster Tools y monitores UptimeRobot en el plan |
| `aabaa8c` | 2026-12-14 | Documentación del endpoint backend monitoreado en UptimeRobot |
| `c793b66` | 2026-12-14 | Carpeta `docs/evidencias/` (`01` a `09`) y `docs/EVIDENCIAS_DESPLIEGUE_SEO.md` |
| `b91f8fc` | 2026-12-15 | Consolidación de `docs/DOCUMENTACION_COMPLETA_SEO_GEO.md` |
| `3decb98` | 2026-12-15 | Unificación inicial de entidad `CoffePlace`, `FAQPage` ampliado y HTML semántico inicial en `#root` |
| `d301bd2` | 2026-12-15 | Renombre completo de marca a **`CafeteriaHuertas`** y dominio **`https://cafeteriahuertas.vercel.app/`** |
| `7ec07ad` | 2026-12-15 | Etiqueta `<meta name="msvalidate.01">` para verificación de `cafeteriahuertas.vercel.app` en Bing |
| `7d8d488` | 2026-12-16 | Enlaces públicos oficiales a `CafeteriaHuertas` (`https://cafeteriahuertas.vercel.app/`) en `README.md` |

---

## 5. Galería Resumida de Capturas de Respaldo

Todas las capturas viven en [docs/evidencias/](evidencias) y están detalladas también en [EVIDENCIAS_DESPLIEGUE_SEO.md](EVIDENCIAS_DESPLIEGUE_SEO.md):
- `01-google-search-console-disponible.png` — Inspección URL en tiempo real (*"La URL está disponible para Google"*).
- `02-google-rich-results-test.png` — Prueba de Resultados Enriquecidos inicial.
- `03-bing-webmaster-tools-sitemap.png` — Bing Webmaster Tools (`sitemap.xml` `Success`, `3` URLs).
- `04-uptimerobot-monitores-up.png` — UptimeRobot (`3 Up / 0 Down`).
- `05-google-business-coffeplace.png` — Google Search Local Pack inicial.
- `06-bing-places-cafeplace.png` — Bing Lugares para Empresas (`CafePlace`, `Comprobación en curso`).
- `07-vercel-produccion-tienda.png` — Catálogo público en Vercel (`/store`).
- `08-google-search-console-sitemaps.png` — Search Console Sitemaps (`/sitemap.xml` `Correcto`).
- `09-vercel-produccion-inicio.png` — Asistente IA en producción consultando inventario en vivo vía MCP.
- `10-google-search-coffeplace-indexado.png` — Aparición indexada inicial en Google Search.
- `11-google-ai-overview-coffeplace.png` — Google AI Overview respondiendo con datos exactos antes del renombre (`CoffePlace que vende`).
- `12-google-ai-overview-cafeteriahuertas.png` — Google AI Overview mostrando **`CafeteriaHuertas`** en 1.º lugar sin personalización (`pws=0`).
- `13-pagespeed-cafeteriahuertas.png` — Auditoría oficial **PageSpeed Insights móvil** (`16 dic 2026, 10:01`): **Rendimiento `84` · Accesibilidad `88` · Prácticas recomendadas `100` · SEO `100`** (`TBT: 0 ms`, `LCP: 1,5 s`).

---

## 6. Progreso Verificado Hoy (`16 dic 2026`) y Pendientes Restantes

> [!IMPORTANT]
> **Regla crítica:** **No volver a cambiar el nombre (`CafeteriaHuertas`) ni el dominio (`https://cafeteriahuertas.vercel.app/`)**. Cada cambio reinicia el reloj de rastreo e indexación en Google desde cero.

### Verificado y completado hoy (`16 dic 2026`)
- **Google AI Overview (`CafeteriaHuertas`, `pws=0`):** Sin personalización, la *Visión general creada por IA* de Google ya responde de inicio describiendo directamente a **`CafeteriaHuertas`** en Antonio Vega Muñoz, Cuenca, horarios y productos.
- **Bing Webmaster Tools (`cafeteriahuertas.vercel.app`):** El `sitemap.xml` pasó a **Status: `Success`**, **Last crawl: `12/15/2026`**, **URLs discovered: `3`**, **Errors: `0`**.
- **Backlink público en GitHub:** `README.md` de `J7pultra/CafeteriaSistema` actualizado (`7d8d488`) con enlaces directos a `https://cafeteriahuertas.vercel.app/`, `/store` y `/chat`.
- **Auditoría PageSpeed Insights móvil (`16 dic 2026, 10:01`):** **SEO `100/100`**, **Prácticas recomendadas `100/100`**, **Accesibilidad `88/100`**, **Rendimiento `84/100`** (`FCP: 1,5 s`, `LCP: 1,5 s`, `TBT: 0 ms`).

### Pendientes restantes
1. **Google Search Console — Solicitar indexación tras ventana móvil de 24 horas (hoy después de las `13:00`):**
   - A las `09:59` aún estaba activa la cuota de 24h del día anterior (`12:40` del `15 dic`). Entrar a [Google Search Console](https://search.google.com/search-console?resource_id=https%3A%2F%2Fcafeteriahuertas.vercel.app%2F) después de las `13:00` y pulsar **Solicitar indexación** para `/`, `/store`, `/chat` (y en `cafeteria-sistema.vercel.app/`).
2. **Verificar indexación pública web (`pws=0`) tras el rastreo:**
   - Comprobar `site:cafeteriahuertas.vercel.app` y `CafeteriaHuertas que vende` en ventana incógnita cuando Google procese el rastreo.
3. **Reseñas y perfiles sociales de `CafeteriaHuertas`:**
   - Conseguir al menos **3 a 5 reseñas reales** en la ficha de Google Maps de **`CafeteriaHuertas`** (mencionando `CafeteriaHuertas` y productos) + fotos del local/menú.
4. **Bing Places (`CafePlace` → `CafeteriaHuertas`):**
   - Aún no llega el correo/PIN de verificación de Microsoft Bing Places. Al llegar el PIN, actualizar el nombre a **`CafeteriaHuertas`** y el sitio web a `https://cafeteriahuertas.vercel.app/`.
