<div align="center">

<img src="./docs/assets/hero-banner.svg" alt="CafeteriaHuertas — Sistema Café Enterprise" width="100%" />

<br />

[![Demo en Vivo](https://img.shields.io/badge/Live_Demo-cafeteriahuertas.vercel.app-D97706?style=for-the-badge&logo=vercel&logoColor=white)](https://cafeteriahuertas.vercel.app/)
[![Java](https://img.shields.io/badge/Java-17%2F21-007396?style=for-the-badge&logo=openjdk&logoColor=white)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.3.5-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Spring AI](https://img.shields.io/badge/Spring_AI-MCP_WebFlux-B45309?style=for-the-badge&logo=spring&logoColor=white)](https://spring.io/projects/spring-ai)
[![Python](https://img.shields.io/badge/Python-3.12-3776AB?style=for-the-badge&logo=python&logoColor=white)](https://www.python.org/)
[![React](https://img.shields.io/badge/React-19-61DAFB?style=for-the-badge&logo=react&logoColor=0A0A0A)](https://react.dev/)
[![PostgreSQL](https://img.shields.io/badge/Neon-PostgreSQL_18-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)](https://neon.tech/)
[![Redis](https://img.shields.io/badge/Redis-Key_Value-DC382D?style=for-the-badge&logo=redis&logoColor=white)](https://redis.io/)

<br />

**Plataforma empresarial Full-Stack de e-commerce, gestión de baristas, inventario y Sommelier IA (MCP) para CafeteriaHuertas — Cuenca, Ecuador.**

[🌐 Sitio Oficial](https://cafeteriahuertas.vercel.app/) · [🛒 Tienda Online](https://cafeteriahuertas.vercel.app/store) · [🤖 Sommelier IA](https://cafeteriahuertas.vercel.app/chat) · [📈 SEO/GEO](./docs/DOCUMENTACION_COMPLETA_SEO_GEO.md)

</div>

<img src="./docs/assets/section-divider.svg" alt="" width="100%" />

## 🌐 Despliegue Cloud en Producción ($0 / mes)

<div align="center">

| Capa | Proveedor | Servicio / URL | Estado |
| :--- | :--- | :--- | :---: |
| **Frontend + SEO/GEO** | Vercel Hobby | [`cafeteriahuertas.vercel.app`](https://cafeteriahuertas.vercel.app/) | 🟢 Live |
| **Backend Core** | Render Docker | `coffee-backend` (Spring Boot 3.3.5) | 🟢 Live |
| **Servidor MCP** | Render Docker | `coffee-mcp-server` (`27` tools WebFlux) | 🟢 Live |
| **Orquestador IA** | Render Docker | `coffee-mcp-client` (Starlette + Gemini + Edge-TTS) | 🟢 Live |
| **Base de Datos** | Neon | PostgreSQL 18 SSL (`sa-east-1`) | 🟢 Live |
| **Caché y 2FA** | Render Key Value | Redis / Valkey (memoria IA + caché semántica) | 🟢 Live |

</div>

<img src="./docs/assets/section-divider.svg" alt="" width="100%" />

## 🏗️ Arquitectura en Vivo

<div align="center">
  <img src="./docs/assets/architecture-flow.svg" alt="Diagrama animado de arquitectura CafeteriaHuertas" width="100%" />
</div>

<img src="./docs/assets/section-divider.svg" alt="" width="100%" />

## ✨ Características Clave

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>☕ E-Commerce &amp; Gestión Operativa</h3>
      <ul>
        <li>Catálogo público de café de especialidad, bebidas calientes/frías y repostería.</li>
        <li>Carrito sincronizado, pedidos en línea, clientes frecuentes y control de stock.</li>
        <li>Panel para baristas y administración con respuestas tipadas <code>ApiResponse&lt;T&gt;</code>.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>🤖 Sommelier IA &amp; MCP (WebMCP)</h3>
      <ul>
        <li><code>27</code> herramientas <code>@Tool</code> en Spring AI WebFlux (<code>/mcp/sse</code> y puente HTTP).</li>
        <li>Acciones visuales sobre la UI (<code>TYPE_AND_SEARCH</code>, <code>HIGHLIGHT</code>, <code>NAVIGATE</code>).</li>
        <li>Confirmación 2FA en Redis (TTL 60s), caché multinivel y síntesis de voz Edge-TTS.</li>
      </ul>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>🔐 Seguridad PBAC &amp; Auditoría</h3>
      <ul>
        <li><b>23 permisos granulares</b> en PostgreSQL (<code>@PreAuthorize("hasAuthority(...)")</code>).</li>
        <li><code>PromptShield</code>, <code>RateLimiter</code> y sanitización DLP en el gateway IA.</li>
        <li>Auditoría inmutable (<code>REQUIRES_NEW</code>) + trazabilidad <code>X-Correlation-Id</code>.</li>
      </ul>
    </td>
    <td width="50%" valign="top">
      <h3>📈 SEO Local &amp; GEO</h3>
      <ul>
        <li>Datos estructurados Schema.org <code>CafeOrCoffeeShop</code> con horarios explícitos.</li>
        <li><code>robots.txt</code>, <code>sitemap.xml</code>, <code>llms.txt</code> y <code>.well-known/ard.json</code>.</li>
        <li>Verificado en Google Search Console, Bing Webmaster Tools y UptimeRobot.</li>
      </ul>
    </td>
  </tr>
</table>

<img src="./docs/assets/section-divider.svg" alt="" width="100%" />

## 🚀 Arranque Local con Docker Compose

```bash
git clone https://github.com/J7pultra/CafeteriaSistema.git
cd CafeteriaSistema
cp .env.example .env
# Completa GEMINI_API_KEY, JWT_SECRET (>=64 hex), POSTGRES_PASSWORD y ADMIN_PASSWORD
docker compose up --build -d
```

| Servicio | URL Local |
| :--- | :--- |
| **Frontend Web** | `http://localhost:3000` |
| **Backend Swagger UI** | `http://localhost:8088/swagger-ui.html` |
| **Cliente MCP (Starlette)** | `http://localhost:8000/healthz` · `/api/tools` |
| **Servidor MCP (Spring AI)** | `http://localhost:8001/healthz` · `/mcp/sse` |

<details>
<summary><b>🧪 Ver comandos de pruebas automatizadas</b></summary>

```bash
mvn -f backend/pom.xml test
mvn -f servidor_service_mcp/pom.xml test
pytest cliente_service_mcp/tests
npm --prefix frontend test && npm --prefix frontend run build
```

</details>

<img src="./docs/assets/section-divider.svg" alt="" width="100%" />

## 📚 Documentación

- 📘 [**ARQUITECTURA_SISTEMA.md**](./ARQUITECTURA_SISTEMA.md) — Diseño multicapa completo.
- 📈 [**docs/DOCUMENTACION_COMPLETA_SEO_GEO.md**](./docs/DOCUMENTACION_COMPLETA_SEO_GEO.md) — Estrategia SEO local y GEO.
- ☁️ [**REPORTE_DESPLIEGUE_SEO.md**](./REPORTE_DESPLIEGUE_SEO.md) — Reporte de despliegue cloud `$0`.
- 🌿 [**GITFLOW.md**](./GITFLOW.md) — Flujo de ramas y convenciones.

<div align="center">
<br />
<img src="./docs/assets/section-divider.svg" alt="" width="100%" />
<sub>Desarrollado por <b>J7pultra</b> · CafeteriaHuertas © 2026</sub>
</div>
