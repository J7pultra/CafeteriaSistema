# Documentación Técnica Paso a Paso: Despliegue en la Nube, SEO, GEO y Navegación Agéntica — CafeteriaHuertas

**Proyecto:** Sistema de Gestión y Tienda Digital de Cafetería (`SistemaCafe` / **CafeteriaHuertas**)  
**Autor:** Juan Huertas  
**URL Oficial de Producción:** `https://cafeteriahuertas.vercel.app/`  
**Fecha de consolidación final:** 18 de diciembre de 2026  

---

## 1. Resumen Ejecutivo

Este documento detalla de forma cronológica, técnica y verificable todo el proceso ejecutado desde el **9 hasta el 18 de diciembre de 2026** para llevar el sistema **CafeteriaHuertas** desde entorno local a producción gratuita en la nube, hacerlo descubrible por buscadores tradicionales (**SEO** — Google y Bing), comprensible para respuestas generativas (**GEO** — *Generative Engine Optimization* / *Visión general creada por IA*), visible en búsquedas locales (**Google Business Profile / Maps** y **Bing Places**) y compatible con agentes autónomos (**Navegación agéntica 4/4** mediante `llms.txt`, `ard.json` y accesibilidad DOM).

### Resultados Verificados al Cierre (18 dic 2026)

| Auditoría / Plataforma | Resultado Verificado | Fecha / Hora |
| --- | --- | --- |
| **PageSpeed Insights (Móvil)** | **94** Rendimiento · **94** Accesibilidad · **100** Prácticas recomendadas · **100** SEO · **4/4** Navegación agéntica | 18 dic 2026, 10:21:01 |
| **Google Rich Results Test** | **2 elementos válidos** (`Empresas locales` + `Organización`), **0 errores** y **0 advertencias** | 18 dic 2026, 10:18:41 |
| **Frontend Build y Tests** | `oxlint` (`0` errores) · `vitest` (`9` archivos, `40/40` tests) · `vite build` (`1.20 s`) | 18 dic 2026 |
| **Endpoints Agénticos en Vivo** | `/llms.txt` (`HTTP 200`, `text/plain`) · `/.well-known/ard.json` (`HTTP 200`, `application/json`) · `/cafeteriahuertas-og.png` (`HTTP 200`, `image/png`) · `/robots.txt` (`HTTP 200`) | 18 dic 2026 |
| **IndexNow (Bing / Motores)** | `https://api.indexnow.org/indexnow` con llave `a9d4e8f21b3c460785a9e2d1c4f0b738.txt` → **`HTTP 200`** | 18 dic 2026 |
| **Google Business Profile** | **Descripción** actualizada con precios unitarios y retiro en barra **aprobada en vivo**; **Opciones de servicio** (`Ofrece entrega a domicilio: No`, `Para llevar: Sí`) enviadas (*revisión estándar de hasta 10 min*) | 18 dic 2026 |
| **UptimeRobot** | Monitores HTTP activos para evitar suspensión en Render Free y verificar disponibilidad continua | Activo |

---

## 2. Arquitectura y Stack en la Nube (Costo \$0 USD)

| Capa | Plataforma | Servicio / Recurso | URL / Identificador |
| --- | --- | --- | --- |
| **Frontend SPA** | Vercel | Sitio web React + Vite | `https://cafeteriahuertas.vercel.app/` |
| **Backend API** | Render Web Service | Spring Boot / REST API | `https://coffee-backend-nx9y.onrender.com` |
| **Servidor MCP** | Render Web Service | Herramientas MCP de negocio | `https://coffee-mcp-server-nf3q.onrender.com` |
| **Cliente MCP / Voz** | Render Web Service | Asistente IA + SSE + Voz | `https://coffee-mcp-client.onrender.com` |
| **Base de Datos** | Neon | PostgreSQL Serverless | `ep-gentle-mouse-b63psqd6.c-2.sa-east-1.aws.neon.tech` |
| **Caché / Cola** | Render Key Value | Valkey (Redis compatible) | `red-dcco63k0916s738e8am0` |
| **Monitoreo 24/7** | UptimeRobot | Monitores HTTP continuos | Frontend, Backend y Cliente MCP |

---

## 3. Desarrollo Paso a Paso (Cronología Técnica Completa)

### Paso 1 — Preparación del código y despliegue en nube gratuita (09 dic 2026)

1. **Adaptación a puertos e infraestructura cloud (`3792a7a`):**
   - Se parametrizaron las variables de entorno en backend, servidor MCP, cliente MCP y frontend (`VITE_MCP_BASE_URL` y orígenes CORS para `*.vercel.app` / `*.onrender.com`).
   - Se configuró `frontend/vercel.json` para habilitar el enrutamiento SPA hacia `/index.html` y encabezados HTTP iniciales.
   - Se documentó el despliegue de base de datos en **Neon** (SSL requerido), caché en **Render Key Value**, los 3 servicios web en **Render** y el frontend en **Vercel** (`b09fa3f`).
2. **Diseño 100% responsivo móvil (`d34e93f`):**
   - Al probar el enlace en dispositivos móviles se detectó desbordamiento horizontal y necesidad de zoom. Se ajustó la cabecera con menú hamburguesa, grillas adaptables y modales responsivos.
3. **Resiliencia para cold starts del plan gratuito (`f074a38`):**
   - Dado que Render Free suspende servicios tras inactividad, se incrementaron los timeouts de peticiones REST y flujos **SSE** del chat asistente para tolerar el arranque en frío sin cortar respuestas.

---

### Paso 2 — Monitoreo de disponibilidad y pruebas End-to-End (10–14 dic 2026)

1. **Corrección de pruebas y coherencia de marca (`154911b`, `467072b`):**
   - Se corrigió compatibilidad de mocks `Uint8Array` en `vitest` (`Response`) para ejecución estable en CI/Node.
   - Se eliminó una etiqueta provisional residual y se estandarizó el nombre antes de consolidar la marca final.
2. **Configuración de UptimeRobot (`aabaa8c`, `8bd376b`):**
   - Se registraron monitores HTTP en **UptimeRobot** apuntando al frontend, al backend (`/swagger-ui/index.html`) y al cliente MCP, mitigando la hibernación de Render Free y dejando evidencia del **100% de disponibilidad**.
3. **Pruebas funcionales en navegador real (`Brave`):**
   - Se validó en producción el flujo de registro de producto, experiencia de cliente en tienda (`/store`), vista de barista e interacción con el asistente MCP.

---

### Paso 3 — Implementación base de SEO y GEO (14 dic 2026)

1. **SEO dinámico por ruta (`dde9f85`, `ae39aa6`):**
   - Se implementó `frontend/src/components/RouteSeo.tsx` con pruebas unitarias (`routeSeo.test.tsx`) para actualizar dinámicamente `<title>`, `<meta name="description">`, `<link rel="canonical">` y `<meta name="robots">` según la ruta (`/`, `/store`, `/login`, `/dashboard`, `/barista`, etc.), bloqueando rutas privadas mediante `noindex, nofollow`.
   - Se agregó lazy-loading de imágenes para mejorar métricas Core Web Vitals.
2. **Datos estructurados JSON-LD (`Schema.org`) en `frontend/index.html`:**
   - Se definieron bloques JSON-LD con esquema `@type: "CafeOrCoffeeShop"` (subtipo local de cafetería), `Organization`, `openingHoursSpecification` (lunes a viernes `07:00–22:00`; sábados y domingos `08:00–21:00`), `address` en **Antonio Vega Muñoz, Cuenca 010101, Ecuador**, teléfono `+593987454064`, catálogo `hasMenu` (`MenuItem`) y preguntas frecuentes `FAQPage` para responder consultas en lenguaje natural sobre qué vende la cafetería.
3. **Directivas de rastreo (`robots.txt` y `sitemap.xml`):**
   - Se publicaron `frontend/public/robots.txt` (permitiendo rutas públicas `/` y `/store`, restringiendo `/dashboard`, `/barista`, `/admin`, `/login`) y `frontend/public/sitemap.xml`.

---

### Paso 4 — Consolidación de marca y migración a `CafeteriaHuertas` (15–16 dic 2026)

Al revisar resultados iniciales en Google con un nombre previo (`CoffePlace`), existían colisiones con otros locales en Cuenca en resultados y enlaces. Por ello se realizó una unificación integral de identidad:

1. **Cambio de dominio y marca en código y Vercel (`d301bd2`):**
   - Se renombró el proyecto en Vercel y toda la aplicación a **`CafeteriaHuertas`** con URL canónica **`https://cafeteriahuertas.vercel.app/`**.
   - Se actualizó el `README.md` principal enlazando el sitio oficial (`7d8d488`).
2. **Verificación de propiedad en Google Search Console y Bing Webmaster Tools (`558abd9`, `7ec07ad`):**
   - Se insertó la etiqueta meta de verificación de **Google Search Console** y la etiqueta `<meta name="msvalidate.01" ... />` de **Bing Webmaster Tools** en `frontend/index.html`.
3. **Registro e integración en perfiles locales (`Google Business Profile` y `Bing Places`):**
   - Se configuró la ficha de empresa **CafeteriaHuertas** (ID `18105685188534974513`) en Google Business Profile apuntando al sitio oficial `https://cafeteriahuertas.vercel.app/` y catálogo `/store`.
   - Se registró igualmente la ficha en Bing Places para fortalecer la coherencia NAP (*Name, Address, Phone*).

---

### Paso 5 — Estrategia de indexación, Sitemaps e IndexNow (16–17 dic 2026)

1. **Envío de sitemaps y verificación en vivo:**
   - Se envió `https://cafeteriahuertas.vercel.app/sitemap.xml` en **Google Search Console** y en **Bing Webmaster Tools**.
   - Se ejecutó la prueba en tiempo real (*URL Inspection*) en Search Console confirmando **"La URL está disponible para Google"** y **"La página se puede indexar"**.
2. **Diagnóstico del límite de cuota en `*.vercel.app` y mitigación (`55cd09b`, `6d0e306`):**
   - Al usar el botón manual *"Solicitar indexación"* en Search Console sobre un subdominio compartido gratuito (`*.vercel.app`), Google muestra *"Cuota superada: Prueba a enviarla de nuevo mañana"* debido a cuota compartida a nivel del dominio raíz `vercel.app` (no es un error de nuestro sitio).
   - **Mitigación aplicada:** Se añadieron enlaces absolutos canónicos `https://cafeteriahuertas.vercel.app/` y `https://cafeteriahuertas.vercel.app/store` directamente dentro del HTML inicial (`#root`) en `index.html` (`6d0e306`), se incluyó fecha `<lastmod>` actualizada en `sitemap.xml`, se añadió la variante con tilde **`Cafetería Huertas`** para capturar búsquedas con o sin tilde, y se implementó el archivo de verificación **IndexNow** (`frontend/public/a9d4e8f21b3c460785a9e2d1c4f0b738.txt`) para notificar instantáneamente cambios a buscadores compatibles (`55cd09b`).

---

### Paso 6 — Corrección de brechas de Navegación Agéntica, Rich Results y Respuestas de IA (18 dic 2026)

Al auditar el sitio el **18 de diciembre**, se identificaron **4 brechas concretas** en PageSpeed Insights, Google Rich Results Test y la *Visión general creada por IA* de Google. Todas fueron corregidas el mismo día (`42888e8` + actualización de Google Business Profile):

#### 6.1. PageSpeed *"Navegación agéntica"* de `1/4` → `4/4`
- **Problema detectado:**
  - Al solicitar `/llms.txt`, el rewrite global de `vercel.json` devolvía la página HTML de la SPA en lugar de texto Markdown.
  - Faltaba un manifiesto ARD válido (`.well-known/ard.json`).
  - Faltaban nombres accesibles (`aria-label`) en controles clave para lectura por agentes en el árbol de accesibilidad.
- **Solución implementada:**
  1. Se creó `frontend/public/llms.txt` en formato Markdown estructurado con identidad, ubicación, horario, política explícita de entregas/retiro y catálogo con precios unitarios en USD.
  2. Se creó `frontend/public/.well-known/ard.json` cumpliendo el esquema ARD (`entries`, `identifier`, `displayName`, `type`, `url`, `representativeQueries`), referenciado desde `<link rel="ard" href="/.well-known/ard.json">` en `index.html` y con directiva `Agentmap: https://cafeteriahuertas.vercel.app/.well-known/ard.json` en `frontend/public/robots.txt`.
  3. Se actualizaron las reglas de reescritura y cabeceras en `frontend/vercel.json` excluyendo expresamente `llms.txt`, `.well-known/(.*)`, `cafeteriahuertas-og.png` y `a9d4e8f21b3c460785a9e2d1c4f0b738.txt` del catch-all SPA, sirviendo `Content-Type: text/plain; charset=utf-8` para `/llms.txt` y `Content-Type: application/json; charset=utf-8` para `/.well-known/ard.json`.
  4. Se agregaron atributos `aria-label` descriptivos al campo de búsqueda y selector de categorías en `frontend/src/pages/CustomerStorePage.tsx`, así como al campo de mensaje y botón de envío en `frontend/src/components/VoiceChatInputBar.tsx`.
- **Verificación:** PageSpeed Insights ejecutado el **18 dic 2026, 10:21:01** aprobó **4/4 auditorías** de *Navegación agéntica*:
  - `El árbol de accesibilidad tiene un formato correcto` ✔
  - `Cambios de diseño acumulados 0.095` ✔
  - `llms.txt sigue las recomendaciones` ✔
  - `El archivo de manifiesto de ARD es válido` ✔

#### 6.2. Google Rich Results Test: *"Falta el campo image"* → **0 advertencias**
- **Problema detectado:** `1 problema no crítico: Falta el campo "image" (opcional)` en la entidad `CafeOrCoffeeShop`.
- **Solución implementada:** Se generó la imagen oficial `frontend/public/cafeteriahuertas-og.png` (`1200×630 px`, `48,576 bytes`), se configuraron las etiquetas `og:image` / `twitter:image` en `frontend/index.html` y se incorporó `"image": "https://cafeteriahuertas.vercel.app/cafeteriahuertas-og.png"` dentro del JSON-LD (`CafeOrCoffeeShop` y `Organization`).
- **Verificación:** Re-ejecución de la Prueba de Resultados Enriquecidos el **18 dic 2026, 10:18:41** → **`Se han detectado 2 elementos válidos`** (`Empresas locales` y `Organización`), **0 errores** y **0 advertencias**.

#### 6.3. Precios unitarios visibles para Buscadores y Google AI (`"que vende y a que precio"`)
- **Problema detectado:** Aunque la *Visión general creada por IA* ya reconocía productos como Cappuccino Tradicional, Espresso Doble y Croissant Artesanal, indicaba *"no tiene precios unitarios publicados en los resultados disponibles"*.
- **Solución implementada:** Se publicaron precios unitarios explícitos en USD (`Cappuccino Tradicional $3.50`, `Espresso Doble de Especialidad $2.75`, `Croissant Artesanal $2.75`) de manera uniforme en:
  - `<meta name="description">` de `frontend/index.html`,
  - Propiedad `"description"` y preguntas frecuentes `FAQPage` del JSON-LD (`frontend/index.html`),
  - Contenido semántico inicial dentro de `#root` (legible sin ejecutar JavaScript),
  - Archivo `frontend/public/llms.txt` y sección FAQ visible en `frontend/src/pages/CustomerStorePage.tsx`,
  - **Descripción oficial en Google Business Profile**, ya aprobada y publicada en vivo hoy **18 dic 2026**.

#### 6.4. Política de entregas y retiro en barra (`"ofrece envios a domicilio?"`)
- **Problema detectado:** Google mostraba *"No hay constancia verificada de que Cafetería Huertas ofrezca envíos a domicilio en Cuenca"*.
- **Solución implementada:** Se dejó constancia explícita y consistente (**pedidos en línea para retiro en barra y consumo en el local; actualmente sin envío a domicilio propio**) en:
  - Bloque `FAQPage` del JSON-LD y HTML semántico inicial en `frontend/index.html`,
  - Preguntas frecuentes visibles de `/store` (`CustomerStorePage.tsx`) y archivo `llms.txt`,
  - **Descripción de Google Business Profile** (ya publicada en vivo) y sección estructurada **Opciones de servicio** (`Ofrece entrega a domicilio: No`, `Ofrece entrega sin contacto: No`, `Ofrece comida para llevar: Sí`, `Ofrece consumo en el lugar: Sí`, `Servicios en el lugar disponibles: Sí` — actualmente en revisión automática de Google de hasta 10 minutos).

---

## 4. Pruebas, Validación y Re-notificación Final

Antes y después del despliegue final (`42888e8`), se verificaron los siguientes controles técnicos:

1. **Linter (`npx oxlint`):** `0` errores (`16` advertencias preexistentes no bloqueantes).
2. **Pruebas unitarias (`npx vitest run --pool=threads`):** `9` archivos de test, `40/40` pruebas aprobadas.
3. **Compilación TypeScript + Vite (`npm run build`):** Exitosa en `1.20 s`.
4. **Endpoints en producción (`https://cafeteriahuertas.vercel.app/`):**
   - `GET /llms.txt` → `HTTP 200` (`text/plain; charset=utf-8`)
   - `GET /.well-known/ard.json` → `HTTP 200` (`application/json; charset=utf-8`)
   - `GET /cafeteriahuertas-og.png` → `HTTP 200` (`image/png`)
   - `GET /robots.txt` → `HTTP 200`
5. **Notificación a buscadores (`IndexNow`):** Petición POST a `https://api.indexnow.org/indexnow` con código **`HTTP 200`**.

---

## 5. Alcance Realista y Nota sobre Propagación en Google

- Todas las auditorías técnicas bajo control directo del código y de nuestras herramientas de validación (**PageSpeed Insights 4/4, SEO 100**, **Rich Results Test 0 advertencias**, endpoints `llms.txt`/`ard.json`/`sitemap.xml`, `IndexNow HTTP 200` y descripción de **Google Business Profile**) quedaron verificadas al **18 de diciembre de 2026**.
- La actualización de las *Opciones de servicio* en Google Business Profile se encuentra en revisión estándar de Google (*"Tu edición está pendiente. Suele demorar hasta 10 minutos en revisarse"*).
- La refrescura de fragmentos y *Visión general creada por IA* en Google Search (`Descubierta: actualmente sin indexar` para nuevas URLs de un subdominio compartido `*.vercel.app`) depende de la frecuencia de rastreo e indexación interna de Googlebot y puede tomar entre días y semanas para reflejar el nuevo contenido unitario en búsquedas públicas externas, sin poder forzarse más allá de la cuota compartida del dominio `vercel.app`.

---

## 6. Repositorio de Evidencias Visuales

Las capturas actualizadas se encuentran almacenadas en `docs/evidencias/` e integradas en la presentación **`docs/Evidencias_CafeteriaHuertas_Presentacion.docx`**, destacando al cierre:
- `13-pagespeed-cafeteriahuertas.png` — PageSpeed Insights (`94 / 94 / 100 / 100 / 4/4`, 18 dic 2026)
- `27-pagespeed-navegacion-agentica-4de4.png` — Detalle de auditorías agénticas aprobadas (`4/4`)
- `19-rich-results-cafeteriahuertas-hoy.png` — Rich Results Test (`2 elementos válidos`, 0 advertencias, 18 dic 2026)
- `28-google-business-perfil-actualizado.png` — Descripción oficial publicada en Google Business Profile
- `17`, `18`, `20`, `21` — Search Console, Bing Webmaster Tools y UptimeRobot (`100%`).
