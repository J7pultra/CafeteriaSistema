"""
Paquete de memoria y caché multinivel sobre Redis (DB 0/1/2/3) para el cliente MCP.
Reexporta `conversation_memory` (DB 0) y centraliza almacenes 2FA (DB 1), caché semántica (DB 2) y herramientas/catálogo (DB 3).
"""

from .redis_memory import conversation_memory, ConversationMemory

# Interfaz pública principal del paquete de memoria
__all__ = ["conversation_memory", "ConversationMemory"]
