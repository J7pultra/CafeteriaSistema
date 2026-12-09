"""
Módulo de autenticación Zero-Trust y verificación criptográfica JWT (HS256) para el cliente MCP.
Valida la firma del token emitido por el backend Spring Boot en `client_app.py` e ignora cualquier
identidad o rol declarado en el cuerpo HTTP para impedir escalamiento de privilegios.
"""

import base64
import logging
import os
from typing import Any, Dict, List, Optional, Tuple
import jwt

logger = logging.getLogger("mcp-jwt-auth")

# Secreto HMAC compartido con el backend Spring Boot para verificar tokens HS256
RAW_JWT_SECRET = os.getenv(
    "JWT_SECRET",
    "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970"
)


def get_jwt_signing_key() -> bytes:
    """
    Resuelve la clave simétrica de firma HS256 a bytes compatibles con Spring Boot JJWT:
    1. Cadena hexadecimal de 64 caracteres (`HexFormat` / `Keys.hmacShaKeyFor`).
    2. Secreto codificado en Base64 de al menos 32 bytes.
    3. Texto UTF-8 plano como último recurso.
    """
    secret = os.getenv("JWT_SECRET", RAW_JWT_SECRET).strip()
    if len(secret) == 64:
        try:
            return bytes.fromhex(secret)
        except ValueError:
            pass
    try:
        decoded = base64.b64decode(secret)
        if len(decoded) >= 32:
            return decoded
    except Exception:
        pass
    return secret.encode("utf-8")


def normalize_role(roles_claim: Any) -> str:
    """
    Normaliza los claims de roles (`roles`, `role` o `authorities`) al rol principal de aplicación.
    Aplica precedencia estricta de mayor a menor privilegio: `ROLE_ADMIN` > `ROLE_BARISTA` > `ROLE_CUSTOMER`.
    """
    if not roles_claim:
        return "ROLE_CUSTOMER"

    roles_list: List[str] = []
    if isinstance(roles_claim, str):
        roles_list = [roles_claim]
    elif isinstance(roles_claim, (list, tuple, set)):
        roles_list = [str(r) for r in roles_claim]

    # Jerarquía RBAC: evalúa primero ADMIN y luego BARISTA antes de degradar a CUSTOMER
    for r in roles_list:
        up = r.upper()
        if "ADMIN" in up:
            return "ROLE_ADMIN"
    for r in roles_list:
        up = r.upper()
        if "BARISTA" in up:
            return "ROLE_BARISTA"

    return "ROLE_CUSTOMER"


def verify_and_extract_identity(auth_header: Optional[str]) -> Tuple[str, str, Dict[str, Any]]:
    """
    Valida la cabecera HTTP `Authorization: Bearer <jwt>` bajo arquitectura Zero-Trust.
    Parámetros: `auth_header` (cabecera recibida por Starlette en `client_app.py`).
    Retorna `(client_id, user_role, claims)`. Si no existe cabecera o está malformada degrada
    de forma segura a `("guest_user", "ROLE_CUSTOMER", {})`; si el token es inválido o expiró lanza `ValueError` (HTTP 401).
    """
    if not auth_header or not auth_header.strip():
        logger.debug("No Authorization header provided. Defaulting to guest_user / ROLE_CUSTOMER.")
        return "guest_user", "ROLE_CUSTOMER", {}

    parts = auth_header.strip().split()
    if len(parts) != 2 or parts[0].lower() != "bearer":
        logger.warning("Malformed Authorization header: %s", auth_header[:25])
        return "guest_user", "ROLE_CUSTOMER", {}

    token = parts[1].strip()
    signing_key = get_jwt_signing_key()

    try:
        # Regla crítica Zero-Trust: exige firma HS256 válida y verifica expiración (`verify_exp=True`)
        payload = jwt.decode(
            token,
            signing_key,
            algorithms=["HS256"],
            options={"verify_exp": True, "verify_signature": True}
        )
        client_id = payload.get("sub") or payload.get("username") or "authenticated_user"
        roles_claim = payload.get("roles") or payload.get("role") or payload.get("authorities")
        user_role = normalize_role(roles_claim)
        logger.info("JWT verified successfully for user=%s, role=%s", client_id, user_role)
        return client_id, user_role, payload
    except jwt.ExpiredSignatureError:
        logger.warning("Expired JWT token provided.")
        raise ValueError("El token de sesión ha expirado. Por favor, inicia sesión nuevamente.")
    except jwt.InvalidTokenError as exc:
        logger.warning("Invalid JWT signature or format: %s", exc)
        raise ValueError("Token de autenticación no válido.")
