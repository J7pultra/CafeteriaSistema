# syntax=docker/dockerfile:1.4
# ==============================================================================
# Construcción multi-etapa (Multi-stage build) para el frontend de Sistema Café
# Etapa 1: Compilación del bundle estático con Node.js 22 Alpine
# ==============================================================================
FROM node:22-alpine AS builder
WORKDIR /app

# Paso 1: Copiar manifiestos e instalar dependencias determinísticas aprovechando caché de capas
COPY package.json package-lock.json ./
RUN npm ci

# Paso 2: Copiar el código fuente, validar tipos TypeScript (tsc -b) y generar /app/dist
COPY . .
RUN npm run build

# ==============================================================================
# Etapa 2: Imagen final ligera con Nginx 1.27 Alpine para producción
# ==============================================================================
FROM nginx:1.27-alpine AS runner

# Paso 1: Limpiar contenido HTML por defecto de Nginx
RUN rm -rf /usr/share/nginx/html/*

# Paso 2: Copiar únicamente los artefactos compilados desde la etapa builder
COPY --from=builder /app/dist /usr/share/nginx/html

# Paso 3: Aplicar la configuración optimizada de proxy inverso, seguridad y SPA
COPY nginx.conf /etc/nginx/nginx.conf

# Paso 4: Asegurar propiedad y permisos para el usuario sin privilegios 'nginx'
RUN touch /var/run/nginx.pid && \
    chown -R nginx:nginx /var/run/nginx.pid /var/cache/nginx /usr/share/nginx/html

# Puerto HTTP expuesto dentro de la red Docker
EXPOSE 80

# Sonda de salud periódica contra /healthz para orquestación de contenedores
HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=3 \
  CMD wget --quiet --tries=1 --spider http://127.0.0.1/healthz || exit 1

# Ejecutar Nginx en primer plano como PID 1 del contenedor
CMD ["nginx", "-g", "daemon off;"]
