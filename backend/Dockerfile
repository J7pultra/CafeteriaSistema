# syntax=docker/dockerfile:1.4
# ==============================================================================
# Imagen Docker Multi-Etapa: Backend Core Empresarial (Spring Boot 3 / Java 21)
# Expone la API REST conectada a PostgreSQL 16 y Redis 7.2
# ==============================================================================

# ==============================================================================
# Etapa 1: Resolución de dependencias Maven y empaquetado por capas
# ==============================================================================
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /workspace

# Pre-descarga dependencias Maven para aprovechar la caché entre builds
COPY pom.xml .
RUN mvn dependency:go-offline -B || true

# Compila el JAR ejecutable omitiendo tests (los tests se ejecutan en CI/local)
COPY src ./src
RUN mvn clean package -DskipTests -B

# Extrae capas Spring Boot (dependencies/application) para reconstrucciones rápidas
WORKDIR /workspace/target
RUN java -Djarmode=layertools -jar coffee-enterprise-backend-1.0.0-SNAPSHOT.jar extract

# ==============================================================================
# Etapa 2: Runtime JRE 21 Alpine Mínimo y No Privilegiado
# ==============================================================================
FROM eclipse-temurin:21-jre-alpine AS runner
WORKDIR /app

# Usuario sin privilegios de root para ejecutar la JVM
RUN addgroup -S spring && adduser -S spring -G spring

# Copia capas ordenadas de menor a mayor frecuencia de cambio
COPY --from=builder --chown=spring:spring /workspace/target/dependencies/ ./
COPY --from=builder --chown=spring:spring /workspace/target/spring-boot-loader/ ./
COPY --from=builder --chown=spring:spring /workspace/target/snapshot-dependencies/ ./
COPY --from=builder --chown=spring:spring /workspace/target/application/ ./

USER spring:spring

EXPOSE 8080

# Ajustes JVM conscientes de límites cgroup (máximo 75% de RAM, fallo rápido ante OOM)
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
