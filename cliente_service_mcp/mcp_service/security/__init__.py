"""
Paquete de guardrails de seguridad Zero-Trust para el cliente MCP de Sistema Café.
Reexporta el detector de inyecciones (`PromptShield`), el sanitizador DLP (`DataSanitizer`)
y el limitador de tasa por ventana deslizante (`RateLimiter`) consumidos por `chatbot_agent` y `client_app`.
"""

from mcp_service.security.prompt_shield import PromptShield, ShieldDecision, RiskLevel
from mcp_service.security.data_sanitizer import DataSanitizer
from mcp_service.security.rate_limiter import RateLimiter

# Interfaz pública del paquete de seguridad
__all__ = [
    "PromptShield",
    "ShieldDecision",
    "RiskLevel",
    "DataSanitizer",
    "RateLimiter",
]
