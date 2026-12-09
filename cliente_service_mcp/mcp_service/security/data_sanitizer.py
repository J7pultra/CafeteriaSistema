"""
Capa DLP (Data Loss Prevention) de sanitización de salida para el ecosistema MCP.
Redacta tokens JWT, hashes BCrypt, cadenas de conexión de bases de datos, secretos y tarjetas
de crédito antes de emitir respuestas SSE, persistir en caché/memoria o registrar auditoría IA.
"""

import re
from typing import Any, Dict, List, Union


class DataSanitizer:
    """
    Sanitizador DLP sin estado que protege texto plano y estructuras JSON anidadas contra fugas de secretos o PII.
    Es invocado de forma obligatoria en `chatbot_agent` (tanto en modo síncrono como en `_StreamingDLPBuffer`).
    """

    # Patrón de tarjetas de crédito sin formato (Visa, Mastercard, Amex, Diners, Discover)
    CC_PATTERN = re.compile(
        r"\b(?:4[0-9]{12}(?:[0-9]{3})?|5[1-5][0-9]{14}|3[47][0-9]{13}|3(?:0[0-5]|[68][0-9])[0-9]{11}|6(?:011|5[0-9]{2})[0-9]{12})\b"
    )
    # Patrón de tarjetas formateadas en bloques de 4 dígitos separados por espacio o guion
    CC_FORMATTED = re.compile(r"\b(?:\d{4}[ -]?){3}\d{4}\b")

    # Tokens JWT estándar codificados en Base64URL (prefijo eyJ)
    JWT_PATTERN = re.compile(r"\beyJ[A-Za-z0-9-_=]+\.[A-Za-z0-9-_=]+\.?[A-Za-z0-9-_.+/=]*\b")

    # Hashes de contraseñas BCrypt generados por Spring Security
    BCRYPT_PATTERN = re.compile(r"\$2[aby]?\$\d{2}\$[./A-Za-z0-9]{53}")

    # URLs/cadenas JDBC o nativas con credenciales embebidas usuario:clave@host
    DB_URL_PATTERN = re.compile(
        r"(jdbc:)?(postgresql|mysql|mongodb|redis|oracle)://[a-zA-Z0-9_-]+:[^@\s]+@[a-zA-Z0-9.-]+:[0-9]+/[a-zA-Z0-9_-]+",
        re.IGNORECASE,
    )

    # Asignaciones textuales de credenciales (api_key, secret, password, auth_token)
    SECRET_KEY_PATTERN = re.compile(
        r"(api[_-]?key|secret|password|passwd|auth[_-]?token)\s*[:=]\s*['\"]?([a-zA-Z0-9!@#$%^&*()_+=-]{6,})['\"]?",
        re.IGNORECASE,
    )

    @classmethod
    def sanitize_text(cls, text: str) -> str:
        """
        Enmascara secretos y datos financieros dentro de una cadena de texto libre.
        Parámetros: `text` (cadena generada por el LLM, herramienta o entrada a auditar).
        Retorna el texto sanitizado preservando los últimos 4 dígitos de tarjetas por trazabilidad operativa.
        """
        if not text:
            return ""

        # Paso 1: Redactar tokens JWT completos para evitar secuestro de sesión
        sanitized = cls.JWT_PATTERN.sub("[REDACTED_JWT_TOKEN]", text)

        # Paso 2: Redactar hashes BCrypt de contraseñas
        sanitized = cls.BCRYPT_PATTERN.sub("[REDACTED_PASSWORD_HASH]", sanitized)

        # Paso 3: Redactar credenciales dentro de cadenas de conexión de bases de datos
        sanitized = cls.DB_URL_PATTERN.sub(r"\2://[REDACTED_DB_CREDENTIALS]@[HOST]/[DB]", sanitized)

        # Paso 4: Redactar pares clave-valor que expongan API keys o contraseñas
        sanitized = cls.SECRET_KEY_PATTERN.sub(r"\1: [REDACTED_SECRET]", sanitized)

        # Paso 5: Enmascarar números de tarjeta conservando únicamente los últimos 4 dígitos
        def mask_cc(match: re.Match) -> str:
            """Reemplaza dígitos PAN manteniendo sufijo de 4 dígitos según estándar PCI-DSS básico."""
            digits = re.sub(r"\D", "", match.group(0))
            if len(digits) >= 13:
                return f"****-****-****-{digits[-4:]}"
            return "[REDACTED_CARD]"

        sanitized = cls.CC_FORMATTED.sub(mask_cc, sanitized)
        sanitized = cls.CC_PATTERN.sub(mask_cc, sanitized)

        return sanitized

    @classmethod
    def mask_email(cls, email: str) -> str:
        """
        Ofusca parcialmente la parte local de un correo electrónico para proteger PII en logs o resúmenes.
        Parámetros: `email` (dirección de correo). Retorna cadena enmascarada (ej. `c***s@email.com`).
        """
        if not email or "@" not in email:
            return email
        parts = email.split("@")
        user, domain = parts[0], parts[1]
        if len(user) <= 2:
            masked_user = user[0] + "*"
        else:
            masked_user = user[0] + "*" * (len(user) - 2) + user[-1]
        return f"{masked_user}@{domain}"

    @classmethod
    def sanitize_dict(cls, data: Union[Dict[str, Any], List[Any]]) -> Union[Dict[str, Any], List[Any]]:
        """
        Sanitiza recursivamente diccionarios y listas de `tool_data` o payloads de auditoría.
        Regla DLP: cualquier clave cuyo nombre contenga 'password', 'secret', 'token', 'jwt' o 'apikey'
        se reemplaza incondicionalmente por `[REDACTED]`, y todo string restante pasa por `sanitize_text`.
        """
        if isinstance(data, dict):
            new_dict = {}
            for k, v in data.items():
                lower_k = k.lower()
                if any(sec in lower_k for sec in ["password", "secret", "token", "jwt", "apikey"]):
                    new_dict[k] = "[REDACTED]"
                elif isinstance(v, str):
                    new_dict[k] = cls.sanitize_text(v)
                elif isinstance(v, (dict, list)):
                    new_dict[k] = cls.sanitize_dict(v)
                else:
                    new_dict[k] = v
            return new_dict
        elif isinstance(data, list):
            return [cls.sanitize_dict(item) if isinstance(item, (dict, list)) else (cls.sanitize_text(item) if isinstance(item, str) else item) for item in data]
        return data


# Instancia compartida reutilizada en toda la capa de agente y auditoría
data_sanitizer = DataSanitizer()
