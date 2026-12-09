"""
Configuración centralizada e inmutable del servicio MCP (`Settings`) cargada desde variables de entorno.
Centraliza parámetros de conexión con el backend Spring Boot, Redis (DB 0/1/2/3), Gemini API,
guardrails de seguridad, optimización Fast-Path y motores de voz STT/TTS.
"""

import os
from dataclasses import dataclass


def _env_bool(name: str, default: str = "false") -> bool:
    """Convierte una variable de entorno booleana a `bool` tolerando variantes comunes ('true', '1', 'yes', 'on')."""
    return os.getenv(name, default).strip().lower() in ("true", "1", "yes", "on")


@dataclass(frozen=True)
class Settings:
    """
    Contenedor inmutable (`frozen=True`) de configuración operativa para evitar mutaciones en tiempo de ejecución.
    Se instancia como singleton `settings` y alimenta a `client_app`, `chatbot_agent`, `api_client`,
    capas Redis, `PromptShield`, `RateLimiter`, `stt_service` y `tts_service`.
    """

    # Identidad del servidor MCP y versionado de protocolo
    SERVER_NAME: str = os.getenv("MCP_SERVER_NAME", "CoffeeEnterpriseMCP")
    SERVER_VERSION: str = "1.1.0"

    # Conexión REST hacia el backend Spring Boot (catálogo, pedidos, usuarios y auditoría IA)
    BACKEND_BASE_URL: str = os.getenv("BACKEND_BASE_URL", "http://localhost:8080")
    API_TIMEOUT_SECONDS: float = float(os.getenv("API_TIMEOUT_SECONDS", "10.0"))
    AUTH_TOKEN: str = os.getenv("MCP_AUTH_TOKEN", "")

    # Respaldo local en memoria si el backend no responde (desactivado en producción por integridad de datos)
    ENABLE_MOCK_FALLBACK: bool = _env_bool("ENABLE_MOCK_FALLBACK", "false")

    # Guardrails de seguridad: longitud máxima de prompt, límite por minuto y modo estricto del firewall IA
    MAX_PROMPT_LENGTH: int = int(os.getenv("MAX_PROMPT_LENGTH", "4000"))
    RATE_LIMIT_REQUESTS_PER_MINUTE: int = int(os.getenv("RATE_LIMIT_RPM", "60"))
    SHIELD_STRICT_MODE: bool = _env_bool("SHIELD_STRICT_MODE", "true")

    # Configuración de transporte SSE y timeout RPC hacia el servidor de herramientas MCP
    SSE_HOST: str = os.getenv("MCP_SSE_HOST", "0.0.0.0")
    SSE_PORT: int = int(os.getenv("MCP_SSE_PORT", "8000"))
    MCP_TIMEOUT_SECONDS: float = float(os.getenv("MCP_TIMEOUT_SECONDS", "3.0"))

    # Integración con Gemini AI (respeta el modelo configurado sin degradación silenciosa)
    GEMINI_API_KEY: str = os.getenv("GEMINI_API_KEY", "")
    GEMINI_MODEL: str = os.getenv("GEMINI_MODEL", "gemini-3.5-flash-lite")
    GEMINI_TIMEOUT_SECONDS: float = float(os.getenv("GEMINI_TIMEOUT_SECONDS", "20.0"))

    # Redis y caché multinivel aislada por base lógica:
    # DB 0: memoria conversacional, DB 1: confirmación 2FA, DB 2: caché semántica, DB 3: catálogo/herramientas/TTS
    REDIS_HOST: str = os.getenv("REDIS_HOST", "127.0.0.1" if os.name == "nt" else "redis")
    REDIS_PORT: int = int(os.getenv("REDIS_PORT", "6379"))
    REDIS_URL: str = os.getenv("REDIS_URL", "")
    SEMANTIC_CACHE_ENABLED: bool = _env_bool("SEMANTIC_CACHE_ENABLED", "true")
    SEMANTIC_CACHE_THRESHOLD: float = float(os.getenv("SEMANTIC_CACHE_THRESHOLD", "0.90"))
    SEMANTIC_CACHE_TTL_SECONDS: int = int(os.getenv("SEMANTIC_CACHE_TTL_SECONDS", "300"))
    CATALOG_CACHE_TTL_SECONDS: int = int(os.getenv("CATALOG_CACHE_TTL_SECONDS", "60"))
    TOOL_CACHE_TTL_SECONDS: int = int(os.getenv("TOOL_CACHE_TTL_SECONDS", "120"))

    # Optimización de latencia: Fast-Path determinista, ventana deslizante de historial y refresco de esquemas MCP
    FAST_PATH_ENABLED: bool = _env_bool("FAST_PATH_ENABLED", "true")
    FAST_PATH_CONFIDENCE_THRESHOLD: float = float(os.getenv("FAST_PATH_CONFIDENCE_THRESHOLD", "0.90"))
    CHAT_HISTORY_MAX_TURNS: int = int(os.getenv("CHAT_HISTORY_MAX_TURNS", "6"))
    TOOLS_SCHEMA_REFRESH_SECONDS: int = int(os.getenv("TOOLS_SCHEMA_REFRESH_SECONDS", "300"))

    # Síntesis de voz neuronal (Edge TTS en streaming + caché binaria MP3 en Redis DB 3)
    TTS_ENABLED: bool = _env_bool("TTS_ENABLED", "true")
    TTS_VOICE: str = os.getenv("TTS_VOICE", "es-EC-AndreaNeural")
    TTS_RATE: str = os.getenv("TTS_RATE", "+0%")
    TTS_PITCH: str = os.getenv("TTS_PITCH", "+0Hz")
    TTS_CACHE_TTL_SECONDS: int = int(os.getenv("TTS_CACHE_TTL_SECONDS", "600"))

    # Transcripción de voz híbrida local sin costo (faster-whisper CPU int8 para navegadores sin Web Speech API)
    STT_ENABLED: bool = _env_bool("STT_ENABLED", "true")
    STT_MODEL_SIZE: str = os.getenv("STT_MODEL_SIZE", "base")
    STT_LANGUAGE: str = os.getenv("STT_LANGUAGE", "es")
    STT_CACHE_DIR: str = os.getenv("STT_CACHE_DIR", "/app/.cache/whisper" if os.name != "nt" else "")


# Singleton global consumido por todos los módulos del cliente MCP
settings = Settings()
