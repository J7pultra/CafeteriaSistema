# =========================================================================
# DOCKERFILE - SERVIDOR MCP (SPRING BOOT 3.4 + SPRING AI MCP WEBFLUX)
# Expone herramientas de negocio (@Tool) vía HTTP/SSE al cliente MCP Python
# =========================================================================

# 1. Fase de Compilación con Maven y JDK 17
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app

COPY pom.xml .
COPY src ./src

# Genera el JAR autocontenido omitiendo pruebas unitarias durante el build de imagen
RUN mvn clean package -DskipTests

# 2. Fase de Ejecución Liviana (JRE 17 Jammy)
FROM eclipse-temurin:17-jre-jammy
WORKDIR /app

# Utilidades HTTP mínimas para el healthcheck del contenedor
RUN apt-get update && apt-get install -y --no-install-recommends wget curl && rm -rf /var/lib/apt/lists/*

COPY --from=build /app/target/servidor-service-mcp.jar app.jar

EXPOSE 8001

ENV PORT_MCP=8001
ENV BACKEND_BASE_URL=http://backend:8080

# Sonda de disponibilidad que habilita el arranque dependiente de `mcp-client`
HEALTHCHECK --interval=15s --timeout=5s --start-period=20s --retries=5 \
  CMD wget --no-verbose --tries=1 --spider http://localhost:8001/healthz || exit 1

ENTRYPOINT ["java", "-Djava.security.egd=file:/dev/./urandom", "-jar", "app.jar"]
