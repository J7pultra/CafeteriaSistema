# Documentación Completa: SEO, GEO, Indexación y Visibilidad Local — Sistema Café (`CoffePlace`)

**Proyecto:** Sistema Café (`J7pultra/CafeteriaSistema`)  
**URL en Producción:** `https://cafeteria-sistema.vercel.app/`  
**Responsable:** Juan Pablo Huertas Abarca  
**Fecha de consolidación:** 15 de diciembre de 2026  

---

## 1. Objetivo y Resultado Verificado

El objetivo fue posicionar la aplicación web **Sistema Café** en buscadores tradicionales (**Google**, **Bing**), mapas locales (**Google Business Profile**, **Bing Places**) y motores generativos (**GEO**) sin costo de infraestructura (`$0/mes`), de modo que al buscar la marca o consultas locales como *"¿Dónde comprar café en Cuenca?"* o *"CoffePlace"* apareciera tanto el sitio web desplegado en Vercel como la ficha del negocio en Cuenca.

### Resultado comprobado en Google Search (`15 dic 2026`)
Al buscar `CoffePlace` en Google desde Cuenca, el dominio `https://cafeteria-sistema.vercel.app` ya aparece **indexado orgánicamente** con el título **`CoffePlace · Sistema Café — Cafetería en Cuenca y Pedidos ...`** junto al panel lateral de **Google Business Profile**:

![Google Search mostrando CoffePlace Sistema Café ya indexado](evidencias/10-google-search-coffeplace-indexado.png)

---

## 2. Plataformas y Páginas Externas Utilizadas (Qué se hizo y Cómo)

| Plataforma / Página | URL de la Plataforma | Qué se hizo exactamente | Cómo se implementó y resultado |
|---|---|---|---|
| **Vercel** *(Hobby Free Tier)* | `vercel.com` (`https://cafeteria-sistema.vercel.app/`) | Despliegue continuo del frontend SPA (`React 19 + Vite`, raíz `frontend`). | Conectado a `main` de GitHub con variables `VITE_API_BASE_URL` y `VITE_MCP_BASE_URL` apuntando a Render; reglas de enrutamiento y caché en `vercel.json`. |
| **Render** *(Free Tier Docker)* + **Neon** + **Key Value** | `render.com`, `neon.tech` | Hosting gratuito para `coffee-backend` (Spring Boot), `coffee-mcp-server` (Spring AI), `coffee-mcp-client` (Python Starlette), PostgreSQL 18 (Neon) y Redis/Valkey. | Ajuste de puertos `${PORT}`, límites de RAM (`-Xmx320m` / `-Xmx256m`, `STT_ENABLED=false`), pool HikariCP para Neon y timeouts SSE ampliados (`45s`/`75s`) para cold starts. |
| **Google Search Console** | `search.google.com/search-console` | Verificación de dominio, envío de mapa del sitio e inspección en vivo con Googlebot. | Verificada la propiedad `https://cafeteria-sistema.vercel.app/` mediante etiqueta HTML `<meta name="google-site-verification" ...>` en `index.html` (`558abd9`). Enviado `/sitemap.xml` (**Correcto**, **3** páginas descubiertas). Ejecutada inspección **`PROBAR URL PUBLICADA`** (`14 dic 2026, 12:13`): *"La URL está disponible para Google / La página se puede indexar"*. |
| **Google Rich Results Test** | `search.google.com/test/rich-results` | Auditoría oficial de datos estructurados JSON-LD. | Analizada la URL en producción (`14 dic 2026, 11:45:48`), validando **`CoffePlace — Sistema Café`** sin errores críticos (`Empresas locales` + `Organización`). |
| **Google Business Profile** | `google.com/local/business/...` | Vinculación de la ficha comercial local **`CoffePlace`** (`Antonio Vega Muñoz, 010101 Cuenca`) con la web. | Se editó el perfil en Brave y se guardó/publicó **`Sitio web: https://cafeteria-sistema.vercel.app/`**. *(Nota: cambios en descripción, teléfono `0987454064` y enlace `/store` quedaron sujetos a moderación de Google; el sitio web sí persistió publicado).* |
| **Microsoft Bing Webmaster Tools** | `bing.com/webmasters` | Alta del sitio y envío de sitemap para el índice de Bing (usado también por asistentes como Copilot). | Propiedad `https://cafeteria-sistema.vercel.app/` importada directamente desde Google Search Console. Enviado `https://cafeteria-sistema.vercel.app/sitemap.xml` (**Status: `Success`**, **`3` URLs descubiertas**, `0` errores, `12/14/2026`). |
| **Microsoft Bing Places** | `bing.com/forbusiness` | Creación de ficha local **`CafePlace`** para resultados y mapas de Microsoft/Bing. | Registrada dirección (`Vega Muñoz, Cuenca, Azuay 010101, Ecuador`), teléfono `0987454064`, categoría `Cafetería` y sitio web `https://cafeteria-sistema.vercel.app/`. Quedó en estado **`Comprobación en curso`** a la espera del PIN de verificación. |
| **UptimeRobot** | `dashboard.uptimerobot.com/monitors` | Mitigación de reposo (*cold start*) en Render Free cada 5 minutos. | Creados **3 monitores HTTP** cada 5 min (`coffee-backend-nx9y.onrender.com`, `coffee-mcp-client.onrender.com/healthz`, `coffee-mcp-server-nf3q.onrender.com/healthz`). Verificados **`3 Up` / `0 Down` / `0 Paused`**. |
| **GitHub + GitHub Actions** | `github.com/J7pultra/CafeteriaSistema` | Control de versiones, disparo de deploys y pipeline CI. | Corrección de tests en Linux/Node (`467072b`) + tests de `RouteSeo` (`ae39aa6`) dejando 4/4 jobs en verde en CI/CD. |

---

## 3. Cambios Técnicos Implementados en el Código (Cómo se hizo por dentro)

### 3.1 Metadatos base, Verificación y Datos Estructurados (`frontend/index.html`)
1. **Idioma y verificación:** `<html lang="es">` y `<meta name="google-site-verification" content="Z80IyjKjgMmzu1jyzb3RcQf3YZ-WSINSLlRrzSJvceo" />` para aprobar Google Search Console.
2. **Identidad unificada (NAP):** Se corrigió cualquier nombre temporal (commit `154911b`) y se unificó la marca visible como **`CoffePlace · Sistema Café — Cafetería en Cuenca y Pedidos Online`**, acompañada de `<link rel="canonical" href="https://cafeteria-sistema.vercel.app/" />`, `description`, `keywords`, `robots="index, follow"` y **OpenGraph** (`og:type`, `og:locale="es_EC"`, `og:url`, `og:title`, `og:description`).
3. **JSON-LD `CafeOrCoffeeShop`:**
   - Nombre comercial (`CoffePlace — Sistema Café`, `alternateName: "CoffePlace"`), rango de precios (`$$`), especialidades (`servesCuisine`).
   - Ubicación exacta (`PostalAddress` en `Antonio Vega Muñoz, 010101 Cuenca, Azuay, EC`) y coordenadas (`GeoCoordinates`: `-2.9001285`, `-79.0058965`).
   - Horarios estructurados (`openingHoursSpecification`: Lun–Vie `07:00–22:00`, Sáb–Dom `08:00–21:00`).
   - Catálogo estructurado (`hasMenu` → `MenuSection` → `MenuItem` con `Offer` en `USD` para `Cappuccino Tradicional`, `Espresso Doble de Especialidad` y `Croissant Artesanal`).
4. **JSON-LD `FAQPage` (orientado a GEO):**
   - Preguntas y respuestas directas sobre horario de atención, catálogo online (`/store`) y métodos de pago, facilitando que buscadores e IA citen datos verificables.

### 3.2 SEO Dinámico por Ruta para SPA (`RouteSeo.tsx` + `App.tsx`)
En una aplicación *Single Page Application* (React Router), todas las rutas comparten inicialmente el mismo `index.html`. Para evitar títulos y etiquetas duplicadas:
- Se creó [RouteSeo.tsx](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/src/components/common/RouteSeo.tsx) y se montó dentro de `App.tsx`.
- Usando `useLocation().pathname`, actualiza en tiempo real `<title>`, `<meta name="description">`, `og:title`, `og:description`, `og:url`, `<link rel="canonical">` y `<meta name="robots">`:
  - **Rutas públicas indexables (`index, follow`):** `/`, `/store`, `/chat` (con títulos y descripciones propios).
  - **Rutas transaccionales o privadas (`noindex, nofollow`):** `/login`, `/carritocliente`, `/my-orders` y cualquier ruta administrativa (`/dashboard`, `/orders`, `/catalog`, etc.).

### 3.3 Rastreo e Indexación (`robots.txt`, `sitemap.xml` y `vercel.json`)
- **[robots.txt](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/public/robots.txt):** Permite rastrear el sitio público (`Allow: /`), bloquea paneles internos (`/dashboard`, `/audit-logs`, `/customers`, `/baristas`, `/orders`, `/catalog`) y apunta explícitamente a `Sitemap: https://cafeteria-sistema.vercel.app/sitemap.xml`.
- **[sitemap.xml](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/public/sitemap.xml):** Declara las **3 URLs públicas** (`/`, `/store`, `/chat`) con frecuencia y prioridad.
- **[vercel.json](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/vercel.json):**
  - Excluye `robots.txt`, `sitemap.xml`, `favicon.svg`, `icons.svg` y `assets/` de la regla rewrite hacia `/index.html`, garantizando que Googlebot/Bingbot reciban `text/plain` y `application/xml` reales (`HTTP 200`) y no HTML.
  - Agrega políticas `Cache-Control` (`max-age=31536000, immutable` en `/assets/`, `86400` en SVG y `3600` en `sitemap.xml`/`robots.txt`) y cabeceras de seguridad (`X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy`, `Permissions-Policy`).

### 3.4 Contenido Semántico Visible, Rendimiento Móvil y Pruebas
- **[CustomerStorePage.tsx](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/src/pages/CustomerStorePage.tsx):** Se añadió una sección visible con **Horarios de Atención, Ubicación (`CoffePlace · Antonio Vega Muñoz, 010101 Cuenca, Ecuador`) y Preguntas Frecuentes** coherente con el JSON-LD, además de carga diferida de imágenes (`loading="lazy"`, `decoding="async"`).
- **Diseño 100% Responsivo (`d34e93f`):** Corrección de menú móvil, grillas y modales para eliminar desbordamientos horizontales en `375×812` (`scrollWidth === 375`), condición clave para la indexación *mobile-first* de Google.
- **Tolerancia a *cold starts* (`f074a38`):** Timeouts SSE/REST aumentados a `45s`/`75s` en `chatService.ts`.
- **Tests automatizados ([routeSeo.test.tsx](file:///c:/Users/Usuario/OneDrive/Desktop/TWS/SistemaCafe/frontend/src/test/routeSeo.test.tsx)):** Pruebas con Vitest verificando `index, follow` + `canonical` en `/store` y `noindex, nofollow` en `/dashboard`.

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

---

## 5. Galería Resumida de Capturas de Respaldo

Todas las capturas viven en [docs/evidencias/](evidencias) y están detalladas también en [EVIDENCIAS_DESPLIEGUE_SEO.md](EVIDENCIAS_DESPLIEGUE_SEO.md):
- `01-google-search-console-disponible.png` — Inspección URL en tiempo real (*"La URL está disponible para Google"*).
- `02-google-rich-results-test.png` — Prueba de Resultados Enriquecidos (*1 elemento válido: `CoffePlace — Sistema Café`*).
- `03-bing-webmaster-tools-sitemap.png` — Bing Webmaster Tools (`sitemap.xml` `Success`, `3` URLs).
- `04-uptimerobot-monitores-up.png` — UptimeRobot (`3 Up / 0 Down`).
- `05-google-business-coffeplace.png` — Google Search Local Pack (`CoffePlace · Cafetería · Antonio Vega Muñoz`).
- `06-bing-places-cafeplace.png` — Bing Lugares para Empresas (`CafePlace`, `Comprobación en curso`).
- `07-vercel-produccion-tienda.png` — Catálogo público en Vercel (`/store`).
- `08-google-search-console-sitemaps.png` — Search Console Sitemaps (`/sitemap.xml` `Correcto`).
- `09-vercel-produccion-inicio.png` — Asistente IA en producción consultando inventario en vivo vía MCP.
- `10-google-search-coffeplace-indexado.png` — Aparición real indexada en Google Search para `CoffePlace`.

---

## 6. Únicos Pendientes Menores de Seguimiento

1. **Bing Places (`CafePlace`):** ingresar el PIN de verificación cuando llegue para pasar de `Comprobación en curso` a ficha verificada.
2. **Google Business Profile (`CoffePlace`):** una vez avance la moderación/verificación de Google, confirmar horario (`07:00–22:00` L–V / `08:00–21:00` S–D) y teléfono `0987454064`.
3. **Auditoría PageSpeed / Lighthouse móvil:** capturar puntaje oficial de rendimiento/SEO móvil como respaldo adicional.
