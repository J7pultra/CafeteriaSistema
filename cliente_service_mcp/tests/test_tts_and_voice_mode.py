"""
Tests for Neural Streaming TTS Service (`tts_service.py`), `POST /api/tts/stream`,
`voice_mode=true` conversational prompt injection, and Redis DB 2 mode isolation.
"""

import asyncio
from dataclasses import replace
import json
import time
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch
import httpx
import jwt
import pytest

from mcp_service.client.client_app import app
from mcp_service.client.context_router import (
    build_gemini_prompt_parts,
    format_compact_cart,
    route_context,
)
from mcp_service.client.gemini_service import get_system_prompt_for_role
from mcp_service.client.tts_service import (
    TTSAudioService,
    clean_text_for_speech,
)
from mcp_service.config import settings
from mcp_service.memory.semantic_cache import SemanticResponseCache
from mcp_service.security.jwt_auth import get_jwt_signing_key


def _make_customer_jwt() -> str:
    return jwt.encode(
        {"sub": "voice_user_1", "roles": ["ROLE_CUSTOMER"], "exp": int(time.time()) + 3600},
        get_jwt_signing_key(),
        algorithm="HS256",
    )


def test_clean_text_for_speech_strips_markdown_and_normalizes_currency():
    raw = (
        "# Bienvenido a Sistema Café ☕🎉\n"
        "- **Americano Especial** (`SKU` CAF-01): cuesta **$2.50 USD** (stock >= 10% descuento).\n"
        "Visita [el menú en línea](/store) o consulta https://example.com/menu."
    )
    cleaned = clean_text_for_speech(raw)

    assert "**" not in cleaned
    assert "`" not in cleaned
    assert "#" not in cleaned
    assert "[" not in cleaned and "](" not in cleaned
    assert "https://" not in cleaned
    assert "☕" not in cleaned and "🎉" not in cleaned
    assert "2 dólares con 50 centavos" in cleaned
    assert "código CAF-01" in cleaned
    assert "10 por ciento" in cleaned
    assert "el menú en línea" in cleaned

    assert clean_text_for_speech("☕☕ --- ***   ") == ""
    assert clean_text_for_speech("$1.00 USD") == "1 dólar."


@pytest.mark.asyncio
async def test_tts_stream_endpoint_auth_streaming_and_redis_cache_hit():
    token = _make_customer_jwt()
    local_tts = TTSAudioService(redis_host="127.0.0.1", redis_port=59997)
    local_tts._connect_attempted_at = time.monotonic()

    comm_calls = 0

    class FakeCommunicate:
        def __init__(self, text, voice, rate, pitch):
            nonlocal comm_calls
            comm_calls += 1
            self.text = text
            self.voice = voice
            self.rate = rate
            self.pitch = pitch

        async def stream(self):
            yield {"type": "WordBoundary", "offset": 100}
            yield {"type": "audio", "data": b"ID3-MP3-CHUNK-1-"}
            yield {"type": "audio", "data": b"CHUNK-2-AUDIO"}

    fake_edge_tts = SimpleNamespace(Communicate=FakeCommunicate)

    transport = httpx.ASGITransport(app=app)
    with patch("mcp_service.client.client_app.tts_service", local_tts), \
         patch("mcp_service.client.tts_service.edge_tts", fake_edge_tts):
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            # 1. Zero-Trust JWT enforcement on invalid signature
            bad_resp = await client.post(
                "/api/tts/stream",
                json={"text": "Hola"},
                headers={"Authorization": "Bearer invalid.token.sig"},
            )
            assert bad_resp.status_code == 401

            # 2. Empty/non-speakable input -> 400
            empty_resp = await client.post(
                "/api/tts/stream",
                json={"text": "☕ *** ---"},
                headers={"Authorization": f"Bearer {token}"},
            )
            assert empty_resp.status_code == 400

            # 3. First valid request -> streams MP3 from Edge TTS & stores in DB 3 / L1
            resp1 = await client.post(
                "/api/tts/stream",
                json={"text": "El **Americano** cuesta **$2.50 USD**."},
                headers={"Authorization": f"Bearer {token}", "X-Correlation-Id": "tts-trace-1"},
            )
            assert resp1.status_code == 200
            assert "audio/mpeg" in resp1.headers.get("content-type", "")
            assert resp1.headers.get("x-correlation-id") == "tts-trace-1"
            assert resp1.headers.get("x-accel-buffering") == "no"
            assert resp1.headers.get("x-tts-cache") == "MISS"
            assert resp1.content == b"ID3-MP3-CHUNK-1-CHUNK-2-AUDIO"
            assert comm_calls == 1

            # 4. Second identical request -> served instantly from TTS cache without invoking edge-tts
            resp2 = await client.post(
                "/api/tts/stream",
                json={"text": "El Americano cuesta 2 dólares con 50 centavos."},
                headers={"Authorization": f"Bearer {token}", "X-Correlation-Id": "tts-trace-2"},
            )
            assert resp2.status_code == 200
            assert resp2.headers.get("x-tts-cache") == "HIT"
            assert resp2.content == b"ID3-MP3-CHUNK-1-CHUNK-2-AUDIO"
            assert comm_calls == 1


@pytest.mark.asyncio
async def test_tts_stream_cancellation_does_not_cache_partial_audio():
    local_tts = TTSAudioService(redis_host="127.0.0.1", redis_port=59997)
    local_tts._connect_attempted_at = time.monotonic()

    class SlowCommunicate:
        def __init__(self, *_args, **_kwargs):
            pass

        async def stream(self):
            yield {"type": "audio", "data": b"PARTIAL-ONLY-"}
            raise GeneratorExit()

    with patch("mcp_service.client.tts_service.edge_tts", SimpleNamespace(Communicate=SlowCommunicate)):
        gen = local_tts.stream_tts_audio("Hola sistema café.")
        first = await gen.__anext__()
        assert first == b"PARTIAL-ONLY-"
        await gen.aclose()

    assert len(local_tts._local_lru) == 0


def test_voice_mode_preserves_static_prefix_and_isolates_semantic_cache():
    plan = route_context("¿Qué bebidas calientes me recomiendas?", "ROLE_CUSTOMER")
    base_sys = get_system_prompt_for_role("ROLE_CUSTOMER")

    sys_text, tools_text, contents_text = build_gemini_prompt_parts(
        immutable_system_prompt=base_sys,
        plan=plan,
        user_prompt="¿Qué bebidas calientes me recomiendas?",
        conversation_history=[],
        cart_context=format_compact_cart([]),
        compact_catalog_text="1|Americano|BEBIDAS_CALIENTES|2.50|20|Clasico",
        voice_mode=False,
    )
    sys_voice, tools_voice, contents_voice = build_gemini_prompt_parts(
        immutable_system_prompt=base_sys,
        plan=plan,
        user_prompt="¿Qué bebidas calientes me recomiendas?",
        conversation_history=[],
        cart_context=format_compact_cart([]),
        compact_catalog_text="1|Americano|BEBIDAS_CALIENTES|2.50|20|Clasico",
        voice_mode=True,
    )

    assert sys_text == sys_voice
    assert json.dumps(tools_text) == json.dumps(tools_voice)
    assert "MODO VOZ CONVERSACIONAL ACTIVO" not in contents_text[-1]["parts"][0]["text"]
    assert "MODO VOZ CONVERSACIONAL ACTIVO" in contents_voice[-1]["parts"][0]["text"]

    # Redis DB 2 Semantic cache key MUST isolate text vs voice responses
    cache = SemanticResponseCache(redis_host="127.0.0.1", redis_port=59997)
    cache._connect_attempted_at = time.monotonic()
    k_text, b_text, _ = cache.build_keys("¿Cuál es el horario?", "ROLE_CUSTOMER", "1:1", voice_mode=False)
    k_voice, b_voice, _ = cache.build_keys("¿Cuál es el horario?", "ROLE_CUSTOMER", "1:1", voice_mode=True)
    assert k_text != k_voice
    assert b_text != b_voice

    cache.store(
        "¿Cuál es el horario?",
        "ROLE_CUSTOMER",
        "1:1",
        {"reply": "- Sucursal Norte: 07:00 a 20:00", "tool_results": [], "ui_actions": []},
        voice_mode=False,
    )
    assert cache.lookup("¿Cuál es el horario?", "ROLE_CUSTOMER", "1:1", voice_mode=False) is not None
    assert cache.lookup("¿Cuál es el horario?", "ROLE_CUSTOMER", "1:1", voice_mode=True) is None


@pytest.mark.asyncio
async def test_chat_stream_forwards_voice_mode_to_orchestrator():
    token = _make_customer_jwt()
    captured_voice_flags = []

    async def fake_gemini_stream(*_args, **kwargs):
        captured_voice_flags.append(bool(kwargs.get("voice_mode", False)))
        yield {"type": "token", "delta": "Con mucho gusto, hoy te recomiendo nuestro Americano clásico."}
        yield {
            "type": "result",
            "reply": "Con mucho gusto, hoy te recomiendo nuestro Americano clásico.",
            "tool_results": [],
            "ui_actions": [],
            "tool_used": None,
            "tool_data": None,
            "telemetry": {"domain": "CATALOG_SHOPPING", "tools_sent_count": 3},
        }

    fake_cfg = replace(settings, GEMINI_API_KEY="test-key", FAST_PATH_ENABLED=False)
    with patch("mcp_service.client.chatbot_agent.settings", fake_cfg), \
         patch("mcp_service.client.fast_path.settings", fake_cfg), \
         patch("mcp_service.client.chatbot_agent.semantic_cache.alookup", AsyncMock(return_value=None)), \
         patch("mcp_service.client.chatbot_agent.semantic_cache.astore", AsyncMock(return_value=True)), \
         patch("mcp_service.client.chatbot_agent.conversation_memory.aget_history", AsyncMock(return_value=[])), \
         patch("mcp_service.client.chatbot_agent.conversation_memory.aadd_turn", AsyncMock()), \
         patch("mcp_service.client.chatbot_agent.execute_gemini_agent_stream", side_effect=fake_gemini_stream):

        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            resp = await client.post(
                "/api/chat/stream",
                json={"message": "Recomiéndame algo caliente", "current_cart": [], "voice_mode": True},
                headers={"Authorization": f"Bearer {token}", "X-Correlation-Id": "voice-stream-1"},
            )
        assert resp.status_code == 200
        assert captured_voice_flags == [True]
        assert '"voice_mode": true' in resp.text


@pytest.mark.asyncio
async def test_chat_stream_incomplete_spoken_query_fast_path_never_hangs():
    token = _make_customer_jwt()
    store_spy = AsyncMock(return_value=True)
    fake_cfg = replace(settings, GEMINI_API_KEY="test-key", FAST_PATH_ENABLED=True)

    with patch("mcp_service.client.chatbot_agent.settings", fake_cfg), \
         patch("mcp_service.client.fast_path.settings", fake_cfg), \
         patch("mcp_service.client.chatbot_agent.semantic_cache.alookup", AsyncMock(return_value=None)), \
         patch("mcp_service.client.chatbot_agent.semantic_cache.astore", store_spy), \
         patch("mcp_service.client.chatbot_agent.conversation_memory.aget_history", AsyncMock(return_value=[])), \
         patch("mcp_service.client.chatbot_agent.conversation_memory.aadd_turn", AsyncMock()), \
         patch(
             "mcp_service.client.chatbot_agent.execute_gemini_agent_stream",
             side_effect=AssertionError("Should NOT call Gemini on incomplete spoken query"),
         ):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            resp = await client.post(
                "/api/chat/stream",
                json={
                    "message": "Quiero que me digas el precio de",
                    "current_cart": [],
                    "voice_mode": True,
                },
                headers={"Authorization": f"Bearer {token}", "X-Correlation-Id": "voice-incomplete-1"},
            )

    assert resp.status_code == 200
    assert "event: token" in resp.text
    assert "event: done" in resp.text
    assert '"toolUsed": "clarify_incomplete_query"' in resp.text
    assert '"status": "completed"' in resp.text
    assert "producto" in resp.text.lower() or "precio" in resp.text.lower()
    store_spy.assert_not_awaited()


@pytest.mark.asyncio
async def test_chat_stream_timeout_and_exception_always_emit_fallback_and_done():
    token = _make_customer_jwt()

    async def timeout_gemini_stream(*_args, **_kwargs):
        raise asyncio.TimeoutError("Simulated Gemini stall")
        yield  # pragma: no cover

    async def crash_gemini_stream(*_args, **_kwargs):
        raise RuntimeError("Simulated upstream failure")
        yield  # pragma: no cover

    fake_cfg = replace(settings, GEMINI_API_KEY="test-key", FAST_PATH_ENABLED=False)
    for fake_stream in (timeout_gemini_stream, crash_gemini_stream):
        with patch("mcp_service.client.chatbot_agent.settings", fake_cfg), \
             patch("mcp_service.client.fast_path.settings", fake_cfg), \
             patch("mcp_service.client.chatbot_agent.semantic_cache.alookup", AsyncMock(return_value=None)), \
             patch("mcp_service.client.chatbot_agent.semantic_cache.astore", AsyncMock(return_value=True)), \
             patch("mcp_service.client.chatbot_agent.conversation_memory.aget_history", AsyncMock(return_value=[])), \
             patch("mcp_service.client.chatbot_agent.conversation_memory.aadd_turn", AsyncMock()), \
             patch("mcp_service.client.chatbot_agent.execute_gemini_agent_stream", side_effect=fake_stream):
            transport = httpx.ASGITransport(app=app)
            async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
                resp = await client.post(
                    "/api/chat/stream",
                    json={"message": "Recomiéndame un café especial", "current_cart": []},
                    headers={"Authorization": f"Bearer {token}", "X-Correlation-Id": "sse-timeout-1"},
                )

        assert resp.status_code == 200
        assert "event: token" in resp.text
        assert "event: metadata" in resp.text
        assert "event: done" in resp.text
        assert '"status": "completed"' in resp.text


@pytest.mark.asyncio
async def test_stt_transcribe_endpoint_auth_validation_and_whisper_transcription():
    token = _make_customer_jwt()
    fake_cfg = replace(settings, STT_ENABLED=True, STT_MODEL_SIZE="base", STT_LANGUAGE="es")

    transcribe_mock = AsyncMock(
        return_value={"text": "Quiero un cappuccino con leche de almendras", "duration_ms": 38.4}
    )

    transport = httpx.ASGITransport(app=app)
    with patch("mcp_service.client.client_app.settings", fake_cfg), \
         patch("mcp_service.client.client_app.stt_service.transcribe_audio", transcribe_mock):
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            # 1. Zero-Trust JWT enforcement on invalid token
            bad_resp = await client.post(
                "/api/stt/transcribe",
                content=b"\x01" * 256,
                headers={"Authorization": "Bearer forged.jwt.sig", "Content-Type": "audio/wav"},
            )
            assert bad_resp.status_code == 401

            # 2. Raw binary valid audio transcription + X-Correlation-Id echo
            raw_resp = await client.post(
                "/api/stt/transcribe",
                content=b"\x52\x49\x46\x46" + b"\x00" * 256,
                headers={
                    "Authorization": f"Bearer {token}",
                    "Content-Type": "audio/wav",
                    "X-Correlation-Id": "stt-raw-corr-1",
                },
            )
            assert raw_resp.status_code == 200
            raw_json = raw_resp.json()
            assert raw_json["text"] == "Quiero un cappuccino con leche de almendras"
            assert raw_json["duration_ms"] == pytest.approx(38.4)
            assert raw_resp.headers.get("x-correlation-id") == "stt-raw-corr-1"

            # 3. Multipart upload also accepted cleanly
            mp_resp = await client.post(
                "/api/stt/transcribe",
                files={"file": ("voice.webm", b"WEBM" + b"\x01" * 256, "audio/webm")},
                headers={"Authorization": f"Bearer {token}", "X-Correlation-Id": "stt-mp-1"},
            )
            if mp_resp.status_code != 400:  # multipart succeeds whenever python-multipart is installed
                assert mp_resp.status_code == 200
                assert mp_resp.json()["text"] == "Quiero un cappuccino con leche de almendras"

    # 4. Empty audio validation via real service helper
    with patch("mcp_service.client.client_app.settings", fake_cfg):
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            empty_resp = await client.post(
                "/api/stt/transcribe",
                content=b"",
                headers={"Authorization": f"Bearer {token}", "Content-Type": "audio/wav"},
            )
            assert empty_resp.status_code == 400
            assert "EMPTY_AUDIO" in empty_resp.text


def test_stt_anti_hallucination_filters_and_preserves_valid_queries():
    from mcp_service.client.stt_service import collect_filtered_segments, filter_stt_text

    # Single noise fragments / solitary stopwords discarded on final turns
    for noise in ("es", "Es.", "eh", "mm", "el", "la", "de", "un", "y", "o", "a", "que", "si", "aa"):
        assert filter_stt_text(noise, interim=False) == ""

    # Repetitive loops and Whisper silence hallucinations discarded
    assert filter_stt_text("que te llamo, no puedo, no puedo, no puedo.", interim=False) == ""
    assert filter_stt_text("hola, hola, hola", interim=False) == ""
    assert filter_stt_text("Subtítulos realizados por Amara.org", interim=False) == ""
    assert filter_stt_text("Gracias por ver este video [Música]", interim=False) == ""

    # Valid queries preserved intact
    assert filter_stt_text("cuánto cuesta el americano", interim=False) == "cuánto cuesta el americano"
    assert filter_stt_text("hola", interim=False) == "hola"

    # High no_speech_prob and low avg_logprob segments dropped cleanly
    segments = [
        SimpleNamespace(text="ruido lejano", no_speech_prob=0.74, avg_logprob=-0.3),
        SimpleNamespace(text="frase dudosa", no_speech_prob=0.10, avg_logprob=-1.05),
        SimpleNamespace(text="quiero un cappuccino", no_speech_prob=0.05, avg_logprob=-0.22),
    ]
    assert collect_filtered_segments(segments, interim=False) == "quiero un cappuccino"


@pytest.mark.asyncio
async def test_stt_whisper_low_latency_params_and_interim_query_param():
    from mcp_service.client.stt_service import LocalSTTService

    token = _make_customer_jwt()
    captured_calls = []

    class FakeWhisperModel:
        def transcribe(self, _source, **kwargs):
            captured_calls.append(kwargs)
            return (
                [SimpleNamespace(text="quiero un espresso", no_speech_prob=0.05, avg_logprob=-0.2)],
                SimpleNamespace(language="es"),
            )

    local_stt = LocalSTTService()
    local_stt._model = FakeWhisperModel()
    local_stt._model_size_loaded = "base"

    fake_cfg = replace(settings, STT_ENABLED=True, STT_MODEL_SIZE="base", STT_LANGUAGE="es")
    transport = httpx.ASGITransport(app=app)
    with patch("mcp_service.client.client_app.settings", fake_cfg), \
         patch("mcp_service.client.stt_service.settings", fake_cfg), \
         patch("mcp_service.client.client_app.stt_service", local_stt):
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            # 1. Interim preview (?interim=true): low-latency decoding without heavy Silero VAD pass
            resp_interim = await client.post(
                "/api/stt/transcribe?interim=true",
                content=b"\x52\x49\x46\x46" + b"\x00" * 256,
                headers={"Authorization": f"Bearer {token}", "Content-Type": "audio/wav"},
            )
            assert resp_interim.status_code == 200
            assert resp_interim.json()["interim"] is True
            assert resp_interim.json()["text"] == "quiero un espresso"

            # 2. Final turn (?interim=false): full VAD + office anti-hallucination thresholds active
            resp_final = await client.post(
                "/api/stt/transcribe",
                content=b"\x52\x49\x46\x46" + b"\x00" * 256,
                headers={"Authorization": f"Bearer {token}", "Content-Type": "audio/wav"},
            )
            assert resp_final.status_code == 200
            assert resp_final.json()["interim"] is False

    assert len(captured_calls) == 2
    interim_kw, final_kw = captured_calls[0], captured_calls[1]
    for kw in (interim_kw, final_kw):
        assert kw["beam_size"] == 1
        assert kw["best_of"] == 1
        assert kw["without_timestamps"] is True
        assert kw["condition_on_previous_text"] is False
        assert kw["temperature"] == pytest.approx(0.0)
        assert kw["no_speech_threshold"] == pytest.approx(0.65)
        assert kw["log_prob_threshold"] == pytest.approx(-0.80)
        assert kw["compression_ratio_threshold"] == pytest.approx(1.9)

    assert interim_kw["vad_filter"] is False
    assert final_kw["vad_filter"] is True
    assert final_kw["vad_parameters"]["threshold"] == pytest.approx(0.65)
    assert final_kw["vad_parameters"]["min_speech_duration_ms"] == 300
