# syntax=docker/dockerfile:1.4
# ==============================================================================
# Imagen Docker Multi-Etapa: Cliente MCP, Agente Gemini, TTS y STT Whisper
# Se comunica con coffee-mcp-server (8001), coffee-backend (8080) y redis (6379)
# ==============================================================================

# Etapa 1: Construcción de entorno virtual Python y compilación de wheels
FROM python:3.12-slim AS builder

WORKDIR /build

# Herramientas de compilación mínimas para dependencias nativas (luego descartadas)
RUN apt-get update && apt-get install -y --no-install-recommends \
    build-essential \
    && rm -rf /var/lib/apt/lists/*

# Aísla las librerías en /opt/venv para copiarlas limpias al runtime
RUN python -m venv /opt/venv
ENV PATH="/opt/venv/bin:$PATH"

# Instala dependencias Python (Starlette, Gemini, edge-tts, faster-whisper, av<16)
COPY requirements.txt .
RUN pip install --no-cache-dir --upgrade pip && \
    pip install --no-cache-dir -r requirements.txt

# ==============================================================================
# Etapa 2: Imagen Final de Ejecución Sin Privilegios (Rootless)
# ==============================================================================
FROM python:3.12-slim AS runner

WORKDIR /app

# Usuario no privilegiado fijo para cumplimiento de seguridad en contenedores
RUN groupadd -g 10002 mcpuser && \
    useradd -u 10002 -g mcpuser -s /bin/bash -m mcpuser

COPY --from=builder /opt/venv /opt/venv
ENV PATH="/opt/venv/bin:$PATH"
ENV PYTHONPATH="/app:$PYTHONPATH"
ENV PYTHONUNBUFFERED=1

# Copia el código fuente y prepara el directorio persistente de modelos Whisper
COPY . .
RUN mkdir -p /app/.cache/whisper && chown -R mcpuser:mcpuser /app

USER mcpuser:mcpuser

EXPOSE 8000

# Sonda de salud consumida por Docker Compose y Nginx gateway
HEALTHCHECK --interval=20s --timeout=5s --start-period=5s --retries=3 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://localhost:8000/healthz')" || exit 1

# Arranca el servidor Starlette/Uvicorn expuesto en /api/chat/stream, /api/tts/stream y /api/stt/transcribe
CMD ["python", "-m", "mcp_service.client.client_app"]
