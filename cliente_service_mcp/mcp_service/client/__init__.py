"""
Paquete del cliente MCP, orquestador conversacional, motor Gemini y servicios de voz.
Reexporta `CoffeeMCPClient`, `CoffeeChatbotAgent`, `ChatbotResponse` y la instancia singleton `chatbot_agent`.
"""

from mcp_service.client.mcp_client import CoffeeMCPClient
from mcp_service.client.chatbot_agent import CoffeeChatbotAgent, ChatbotResponse, chatbot_agent

# Exportaciones principales consumidas por la capa API Starlette y pruebas de integración
__all__ = [
    "CoffeeMCPClient",
    "CoffeeChatbotAgent",
    "ChatbotResponse",
    "chatbot_agent",
]
