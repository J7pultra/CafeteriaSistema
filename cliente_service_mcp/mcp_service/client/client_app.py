"""
Servicio API ASGI (Starlette/Uvicorn) del Cliente MCP de Sistema Café.
Expone endpoints REST y SSE (`/api/chat`, `/api/chat/stream`, `/api/tts/stream`,
`/api/stt/transcribe`, `/api/metrics/latency`, `/api/tools`, `/healthz`) con ciclo de
vida persistente de pools HTTP, autenticación Zero-Trust JWT y cabecera `Server-Timing`.
"""

import asyncio
from contextlib import asynccontextmanager
import json
import logging
import os
import time
import uuid
from starlette.applications import Starlette
from starlette.responses import JSONResponse, PlainTextResponse, StreamingResponse
from starlette.routing import Route

from mcp_service.client.chatbot_agent import CoffeeChatbotAgent
from mcp_service.client.http_pool import close_loop_pools, get_pooled_client
from mcp_service.client.mcp_client import CoffeeMCPClient
from mcp_service.client.stt_service import MAX_STT_AUDIO_BYTES, stt_service
from mcp_service.client.telemetry import RequestLatencyTrace, metrics_collector
from mcp_service.client.tts_service import (
    build_tts_cache_key,
    clean_text_for_speech,
    sanitize_tts_pitch,
    sanitize_tts_rate,
    sanitize_tts_voice,
    tts_service,
)
from mcp_service.config import settings
from mcp_service.memory.pending_action_store import pending_action_store
from mcp_service.memory.redis_memory import conversation_memory
from mcp_service.memory.tool_cache import tool_cache
from mcp_service.client.gemini_service import fetch_live_catalog_products
from mcp_service.security.jwt_auth import verify_and_extract_identity
from mcp_service.security.rate_limiter import rate_limiter

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger("mcp-client")

mcp_server_url = os.getenv("MCP_SERVER_URL", "http://mcp-server:8001")
mcp_client = CoffeeMCPClient(server_url=mcp_server_url)
chatbot_agent = CoffeeChatbotAgent(mcp_client=mcp_client)

CORS_HEADERS = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Authorization, X-Correlation-Id",
    "Access-Control-Expose-Headers": "X-Correlation-Id, Server-Timing, X-TTS-Cache, X-TTS-Voice",
}


async def _warm_gemini_tls_pool() -> None:
    """Precalienta la conexión TLS keep-alive hacia Gemini sin consumir cuota de generación."""
    if not settings.GEMINI_API_KEY:
        return
    try:
        client = get_pooled_client("gemini", timeout=5.0)
        if client is not None:
            await client.get(
                f"https://generativelanguage.googleapis.com/v1beta/models/{settings.GEMINI_MODEL}?key={settings.GEMINI_API_KEY}",
                timeout=4.0,
            )
    except Exception:
        pass


async def _background_warmup_loop() -> None:
    """Mantiene en segundo plano las cachés de herramientas MCP, snapshot de catálogo, pools TLS y modelo Whisper."""
    await asyncio.gather(
        mcp_client.warm_tools_cache(),
        _warm_gemini_tls_pool(),
        return_exceptions=True,
    )
    try:
        await tool_cache.get_or_fetch_catalog(lambda: fetch_live_catalog_products(trace_id="startup-warmup"))
    except Exception:
        pass
    asyncio.create_task(stt_service.warm_model())

    refresh_interval = max(30, settings.TOOLS_SCHEMA_REFRESH_SECONDS)
    while True:
        await asyncio.sleep(min(45, refresh_interval))
        await _warm_gemini_tls_pool()
        await mcp_client.warm_tools_cache()


@asynccontextmanager
async def lifespan(_app: Starlette):
    """Ciclo de vida Starlette: inicia el calentamiento en segundo plano y drena tareas/pools al apagar."""
    warmup_task = asyncio.create_task(_background_warmup_loop())
    try:
        yield
    finally:
        warmup_task.cancel()
        try:
            await warmup_task
        except asyncio.CancelledError:
            pass
        await chatbot_agent.drain_background_tasks(timeout=3.0)
        await close_loop_pools()


def _format_sse_event(event: str, data: dict) -> str:
    """Serializa un evento Server-Sent Events (`event: ...\ndata: ...\n\n`)."""
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n"


def _parse_body_safe(raw_body: bytes) -> dict:
    """Decodifica el cuerpo JSON tolerando UTF-8 y fallback latin-1."""
    try:
        decoded = raw_body.decode("utf-8")
    except UnicodeDecodeError:
        decoded = raw_body.decode("latin-1", errors="replace")
    return json.loads(decoded) if decoded.strip() else {}


async def chat_handler(request):
    """Endpoint síncrono JSON (`POST /api/chat`) con validación JWT, ejecución del agente y métricas RFC 6797."""
    if request.method == "OPTIONS":
        return JSONResponse({}, headers=CORS_HEADERS)

    trace_id = (request.headers.get("x-correlation-id") or uuid.uuid4().hex[:16]).strip()
    response_headers = {**CORS_HEADERS, "X-Correlation-Id": trace_id}

    try:
        t_auth0 = time.perf_counter()
        auth_header = request.headers.get("authorization")
        try:
            client_id, user_role, claims = verify_and_extract_identity(auth_header)
        except ValueError as auth_err:
            return JSONResponse(
                {
                    "reply": str(auth_err),
                    "error": "UNAUTHORIZED",
                    "ui_actions": [],
                    "blockedByShield": True,
                    "riskLevel": "SUSPICIOUS",
                    "riskScore": 40,
                    "traceId": trace_id,
                },
                status_code=401,
                headers=response_headers,
            )
        auth_ms = (time.perf_counter() - t_auth0) * 1000.0

        body = _parse_body_safe(await request.body())
        user_msg = body.get("message", "")
        current_cart = body.get("current_cart", [])
        voice_mode = bool(body.get("voice_mode", False))

        try:
            res = await chatbot_agent.process_message(
                user_message=user_msg,
                client_id=client_id,
                user_role=user_role,
                current_cart=current_cart,
                trace_id=trace_id,
                user_claims=claims,
                auth_ms=auth_ms,
                voice_mode=voice_mode,
            )
        except TypeError:
            # Compatibility if a unit test patches chatbot_agent.process_message with the legacy signature
            res = await chatbot_agent.process_message(
                user_message=user_msg,
                client_id=client_id,
                user_role=user_role,
                current_cart=current_cart,
                trace_id=trace_id,
            )

        raw_latency = getattr(res, "latency", None)
        latency_dict = raw_latency if isinstance(raw_latency, dict) else {}
        raw_cache_status = getattr(res, "cache_status", None)
        cache_status = raw_cache_status if isinstance(raw_cache_status, str) else "MISS"
        if latency_dict:
            st = RequestLatencyTrace(
                trace_id=trace_id,
                cache_status=str(latency_dict.get("cache_status", cache_status)),
                auth_ms=float(latency_dict.get("auth_ms", auth_ms)),
                security_ms=float(latency_dict.get("security_ms", 0.0)),
                cache_lookup_ms=float(latency_dict.get("cache_lookup_ms", 0.0)),
                context_build_ms=float(latency_dict.get("context_build_ms", 0.0)),
                fast_path_ms=float(latency_dict.get("fast_path_ms", 0.0)),
                llm_phase1_total_ms=float(latency_dict.get("llm_phase1_total_ms", 0.0)),
                mcp_tools_ms=float(latency_dict.get("mcp_tools_ms", 0.0)),
                llm_phase2_total_ms=float(latency_dict.get("llm_phase2_total_ms", 0.0)),
                ttft_ms=float(latency_dict.get("ttft_ms", 0.0)),
                total_ms=float(latency_dict.get("total_ms", 0.0)),
            )
            response_headers["Server-Timing"] = st.to_server_timing_header()

        return JSONResponse(
            {
                "reply": res.reply,
                "tool_results": getattr(res, "tool_results", []),
                "ui_actions": res.ui_actions,
                "toolUsed": res.tool_used,
                "toolData": res.tool_data,
                "riskLevel": (
                    res.risk_level.name
                    if hasattr(res.risk_level, "name")
                    else str(res.risk_level)
                ),
                "riskScore": res.risk_score,
                "blockedByShield": res.blocked_by_shield,
                "auditNotes": res.audit_notes,
                "traceId": trace_id,
                "cache_status": cache_status,
                "latency": latency_dict,
            },
            headers=response_headers,
        )
    except Exception as exc:
        logger.error("[traceId=%s] Chat error: %s", trace_id, exc, exc_info=True)
        return JSONResponse(
            {
                "reply": f"Disculpa, ocurrió un error interno procesando la consulta: {str(exc)}",
                "error": str(exc),
                "blockedByShield": False,
                "riskLevel": "SAFE",
                "riskScore": 0,
                "traceId": trace_id,
            },
            status_code=500,
            headers=response_headers,
        )


async def chat_stream_handler(request):
    """Endpoint SSE en tiempo real (`POST /api/chat/stream`) orientado a TTFT < 1 segundo."""
    if request.method == "OPTIONS":
        return JSONResponse({}, headers=CORS_HEADERS)

    trace_id = (request.headers.get("x-correlation-id") or uuid.uuid4().hex[:16]).strip()
    base_headers = {**CORS_HEADERS, "X-Correlation-Id": trace_id}

    t_auth0 = time.perf_counter()
    auth_header = request.headers.get("authorization")
    try:
        client_id, user_role, claims = verify_and_extract_identity(auth_header)
    except ValueError as auth_err:
        return JSONResponse(
            {
                "reply": str(auth_err),
                "error": "UNAUTHORIZED",
                "ui_actions": [],
                "blockedByShield": True,
                "riskLevel": "SUSPICIOUS",
                "riskScore": 40,
                "traceId": trace_id,
            },
            status_code=401,
            headers=base_headers,
        )
    auth_ms = (time.perf_counter() - t_auth0) * 1000.0

    try:
        body = _parse_body_safe(await request.body())
    except Exception as parse_err:
        return JSONResponse(
            {"error": f"Invalid JSON payload: {parse_err}", "traceId": trace_id},
            status_code=400,
            headers=base_headers,
        )

    user_msg = body.get("message", "")
    current_cart = body.get("current_cart", [])
    voice_mode = bool(body.get("voice_mode", False))

    stream_headers = {
        **base_headers,
        "Cache-Control": "no-cache, no-transform",
        "Connection": "keep-alive",
        "X-Accel-Buffering": "no",
    }

    async def event_generator():
        done_sent = False
        token_sent = False
        cancelled = False
        try:
            try:
                stream_gen = chatbot_agent.process_message_stream(
                    user_message=user_msg,
                    client_id=client_id,
                    user_role=user_role,
                    current_cart=current_cart,
                    trace_id=trace_id,
                    user_claims=claims,
                    auth_ms=auth_ms,
                    voice_mode=voice_mode,
                )
            except TypeError:
                stream_gen = chatbot_agent.process_message_stream(
                    user_message=user_msg,
                    client_id=client_id,
                    user_role=user_role,
                    current_cart=current_cart,
                    trace_id=trace_id,
                )
            async for item in stream_gen:
                ev_name = item.get("event")
                if ev_name == "token":
                    token_sent = True
                elif ev_name == "done":
                    done_sent = True
                yield _format_sse_event(ev_name, item.get("data") or {})
        except asyncio.CancelledError:
            cancelled = True
            logger.debug("[traceId=%s] Client disconnected from /api/chat/stream.", trace_id)
        except Exception as exc:
            logger.error("[traceId=%s] Stream error: %s", trace_id, exc, exc_info=True)
            if not token_sent:
                token_sent = True
                yield _format_sse_event(
                    "token",
                    {"delta": "Disculpa, ocurrió un inconveniente al procesar tu consulta. ¿Podrías repetirlo?"},
                )
            yield _format_sse_event("error", {"error": str(exc), "traceId": trace_id})
        finally:
            if not cancelled and not done_sent:
                yield _format_sse_event("done", {"status": "completed", "traceId": trace_id})

    return StreamingResponse(
        event_generator(),
        media_type="text/event-stream",
        headers=stream_headers,
    )


async def chat_reset_handler(request):
    """Limpia la memoria conversacional (Redis DB 0) y acciones 2FA pendientes (DB 1) del usuario autenticado."""
    if request.method == "OPTIONS":
        return JSONResponse({}, headers=CORS_HEADERS)

    trace_id = (request.headers.get("x-correlation-id") or uuid.uuid4().hex[:16]).strip()
    base_headers = {**CORS_HEADERS, "X-Correlation-Id": trace_id}

    try:
        client_id, _user_role, _claims = verify_and_extract_identity(request.headers.get("authorization"))
    except ValueError as auth_err:
        return JSONResponse({"error": str(auth_err), "traceId": trace_id}, status_code=401, headers=base_headers)

    await asyncio.to_thread(conversation_memory.clear, client_id)
    await asyncio.to_thread(pending_action_store.clear_pending_action, client_id)
    await asyncio.to_thread(tool_cache.bump_catalog_version)
    return JSONResponse({"status": "reset", "clientId": client_id, "traceId": trace_id}, headers=base_headers)


async def tts_stream_handler(request):
    """Endpoint de síntesis de voz neural en streaming (`POST /api/tts/stream`) que entrega chunks MP3."""
    if request.method == "OPTIONS":
        return JSONResponse({}, headers=CORS_HEADERS)

    trace_id = (request.headers.get("x-correlation-id") or uuid.uuid4().hex[:16]).strip()
    base_headers = {**CORS_HEADERS, "X-Correlation-Id": trace_id}

    auth_header = request.headers.get("authorization")
    try:
        client_id, _user_role, _claims = verify_and_extract_identity(auth_header)
    except ValueError as auth_err:
        return JSONResponse(
            {"error": str(auth_err), "traceId": trace_id},
            status_code=401,
            headers=base_headers,
        )

    if not rate_limiter.is_allowed(client_id):
        return JSONResponse(
            {"error": "RATE_LIMIT_EXCEEDED", "traceId": trace_id},
            status_code=429,
            headers=base_headers,
        )

    if not getattr(settings, "TTS_ENABLED", True):
        return JSONResponse(
            {"error": "TTS_DISABLED", "traceId": trace_id},
            status_code=503,
            headers=base_headers,
        )

    try:
        body = _parse_body_safe(await request.body())
    except Exception as parse_err:
        return JSONResponse(
            {"error": f"Invalid JSON payload: {parse_err}", "traceId": trace_id},
            status_code=400,
            headers=base_headers,
        )

    raw_text = str(body.get("text") or "")
    clean_spoken = clean_text_for_speech(raw_text)
    if not clean_spoken:
        return JSONResponse(
            {"error": "EMPTY_SPEECH_TEXT", "traceId": trace_id},
            status_code=400,
            headers=base_headers,
        )

    eff_voice = sanitize_tts_voice(body.get("voice"))
    eff_rate = sanitize_tts_rate(body.get("rate"))
    eff_pitch = sanitize_tts_pitch(body.get("pitch"))
    cache_key = build_tts_cache_key(clean_spoken, eff_voice, eff_rate, eff_pitch)

    preloaded = await tts_service.aget_cached_audio(cache_key)
    cache_hit = preloaded is not None

    audio_iter = tts_service.stream_tts_audio(
        clean_spoken,
        voice=eff_voice,
        rate=eff_rate,
        pitch=eff_pitch,
        preloaded_cached_bytes=preloaded,
        trace_id=trace_id,
    )

    try:
        first_chunk = await audio_iter.__anext__()
    except StopAsyncIteration:
        await audio_iter.aclose()
        return JSONResponse(
            {"error": "EMPTY_AUDIO_STREAM", "traceId": trace_id},
            status_code=502,
            headers=base_headers,
        )
    except Exception as exc:
        await audio_iter.aclose()
        logger.warning("[traceId=%s] TTS synthesis unavailable (%s)", trace_id, exc)
        return JSONResponse(
            {"error": f"TTS synthesis failed: {exc}", "traceId": trace_id},
            status_code=503,
            headers=base_headers,
        )

    async def mp3_generator():
        try:
            yield first_chunk
            async for chunk in audio_iter:
                yield chunk
        except asyncio.CancelledError:
            logger.debug("[traceId=%s] Client aborted /api/tts/stream.", trace_id)
        finally:
            try:
                await audio_iter.aclose()
            except Exception:
                pass

    stream_headers = {
        **base_headers,
        "Cache-Control": "no-cache, no-transform",
        "Connection": "keep-alive",
        "X-Accel-Buffering": "no",
        "X-TTS-Cache": "HIT" if cache_hit else "MISS",
        "X-TTS-Voice": eff_voice,
    }
    return StreamingResponse(
        mp3_generator(),
        media_type="audio/mpeg",
        headers=stream_headers,
    )


def _is_truthy_flag(val: object) -> bool:
    """Interpreta banderas booleanas recibidas por query string o form-data."""
    if isinstance(val, bool):
        return val
    if val is None:
        return False
    return str(val).strip().lower() in ("1", "true", "yes", "on")


async def stt_transcribe_handler(request):
    """Endpoint de transcripción de voz local (`POST /api/stt/transcribe`) con `faster-whisper` CPU int8."""
    if request.method == "OPTIONS":
        return JSONResponse({}, headers=CORS_HEADERS)

    trace_id = (request.headers.get("x-correlation-id") or uuid.uuid4().hex[:16]).strip()
    base_headers = {**CORS_HEADERS, "X-Correlation-Id": trace_id}

    auth_header = request.headers.get("authorization")
    try:
        client_id, _user_role, _claims = verify_and_extract_identity(auth_header)
    except ValueError as auth_err:
        return JSONResponse(
            {"error": str(auth_err), "traceId": trace_id},
            status_code=401,
            headers=base_headers,
        )

    if not rate_limiter.is_allowed(client_id):
        return JSONResponse(
            {"error": "RATE_LIMIT_EXCEEDED", "traceId": trace_id},
            status_code=429,
            headers=base_headers,
        )

    if not getattr(settings, "STT_ENABLED", True):
        return JSONResponse(
            {"error": "STT_DISABLED", "traceId": trace_id},
            status_code=503,
            headers=base_headers,
        )

    content_type = request.headers.get("content-type") or ""
    audio_bytes = b""
    filename: str | None = None
    lang_override: str | None = None
    is_interim = _is_truthy_flag(request.query_params.get("interim"))

    try:
        if "multipart/form-data" in content_type.lower():
            form = await request.form()
            file_field = form.get("file")
            if file_field is not None and hasattr(file_field, "read"):
                filename = getattr(file_field, "filename", None)
                file_ct = getattr(file_field, "content_type", None) or content_type
                audio_bytes = await file_field.read()
                content_type = file_ct or content_type
            lang_val = form.get("language")
            if isinstance(lang_val, str) and lang_val.strip():
                lang_override = lang_val.strip()
            if not is_interim and "interim" in form:
                is_interim = _is_truthy_flag(form.get("interim"))
        else:
            audio_bytes = await request.body()
    except Exception as read_err:
        return JSONResponse(
            {"error": f"INVALID_AUDIO_UPLOAD: {read_err}", "traceId": trace_id},
            status_code=400,
            headers=base_headers,
        )

    if len(audio_bytes) > MAX_STT_AUDIO_BYTES:
        return JSONResponse(
            {"error": "AUDIO_TOO_LARGE", "traceId": trace_id},
            status_code=413,
            headers=base_headers,
        )

    try:
        result = await stt_service.transcribe_audio(
            audio_bytes,
            filename=filename,
            content_type=content_type,
            language=lang_override,
            interim=is_interim,
        )
    except ValueError as val_err:
        return JSONResponse(
            {"error": str(val_err), "traceId": trace_id},
            status_code=400,
            headers=base_headers,
        )
    except Exception as stt_err:
        logger.warning("[traceId=%s] Whisper STT failed: %s", trace_id, stt_err)
        return JSONResponse(
            {"error": f"STT_FAILED: {stt_err}", "traceId": trace_id},
            status_code=503,
            headers=base_headers,
        )

    return JSONResponse(
        {
            "text": result.get("text", ""),
            "duration_ms": result.get("duration_ms", 0.0),
            "interim": is_interim,
            "traceId": trace_id,
        },
        headers=base_headers,
    )


async def healthz_handler(request):
    """Probe de salud (`/healthz`); devuelve JSON con latencia acumulada si `?details=1` o `Accept: application/json`."""
    if request.query_params.get("details") in ("1", "true") or "application/json" in (request.headers.get("accept") or ""):
        return JSONResponse(
            {"status": "OK", "service": settings.SERVER_NAME, "latency": metrics_collector.summary()},
            headers=CORS_HEADERS,
        )
    return PlainTextResponse("OK", headers=CORS_HEADERS)


async def metrics_handler(request):
    """Endpoint protegido de telemetría de latencia y caché (`/api/metrics/latency`, solo ADMIN/BARISTA)."""
    if request.method == "OPTIONS":
        return JSONResponse({}, headers=CORS_HEADERS)
    auth_header = request.headers.get("authorization")
    if not auth_header:
        return JSONResponse({"error": "UNAUTHORIZED"}, status_code=401, headers=CORS_HEADERS)
    try:
        _, user_role, _ = verify_and_extract_identity(auth_header)
    except ValueError as auth_err:
        return JSONResponse({"error": str(auth_err)}, status_code=401, headers=CORS_HEADERS)
    if "ADMIN" not in user_role.upper() and "BARISTA" not in user_role.upper():
        return JSONResponse({"error": "FORBIDDEN"}, status_code=403, headers=CORS_HEADERS)
    return JSONResponse(
        {"service": settings.SERVER_NAME, "metrics": metrics_collector.summary()},
        headers=CORS_HEADERS,
    )


async def tools_handler(request):
    """Expone en JSON las herramientas MCP descubiertas dinámicamente desde el servidor Java."""
    if request.method == "OPTIONS":
        return JSONResponse({}, headers=CORS_HEADERS)
    tools = await mcp_client.list_available_tools()
    return JSONResponse(tools, headers=CORS_HEADERS)


app = Starlette(
    lifespan=lifespan,
    routes=[
        Route("/api/chat", chat_handler, methods=["POST", "OPTIONS"]),
        Route("/api/chat/stream", chat_stream_handler, methods=["POST", "OPTIONS"]),
        Route("/api/chat/reset", chat_reset_handler, methods=["POST", "OPTIONS"]),
        Route("/api/tts/stream", tts_stream_handler, methods=["POST", "OPTIONS"]),
        Route("/api/stt/transcribe", stt_transcribe_handler, methods=["POST", "OPTIONS"]),
        Route("/api/metrics/latency", metrics_handler, methods=["GET", "OPTIONS"]),
        Route("/healthz", healthz_handler, methods=["GET"]),
        Route("/api/tools", tools_handler, methods=["GET", "OPTIONS"]),
    ],
)

if __name__ == "__main__":
    import uvicorn

    port = int(os.getenv("PORT", "8000"))
    logger.info("Starting MCP Client on port %s, target MCP Server: %s", port, mcp_server_url)
    uvicorn.run(app, host="0.0.0.0", port=port)
