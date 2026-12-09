"""
Instrumentación de latencia por etapa (`RequestLatencyTrace`), cabecera RFC 6797 `Server-Timing`
y agregador estadístico thread-safe (`LatencyMetricsCollector`) para observabilidad de rendimiento.
Alimenta los logs estructurados, respuestas `/api/chat` y el endpoint protegido `/api/metrics/latency`.
"""

from collections import deque
from dataclasses import dataclass, field
import logging
import math
import threading
from typing import Any, Deque, Dict, List

logger = logging.getLogger("mcp-telemetry")


@dataclass
class RequestLatencyTrace:
    """
    Traza cronométrica de un turno conversacional desglosada por etapa de ejecución:
    auth, seguridad, caché DB 2, construcción de contexto, Fast-Path, LLM fases 1/2, MCP tools, TTFT y total.
    """

    trace_id: str = ""
    role: str = "ROLE_CUSTOMER"
    domain: str = "GENERAL"
    cache_status: str = "MISS"  # HIT_EXACT | HIT_SEMANTIC | FAST_PATH | MISS_STREAM | MISS | BLOCKED
    tools_sent_count: int = 0
    gemini_cached_tokens: int = 0
    gemini_prompt_tokens: int = 0

    auth_ms: float = 0.0
    security_ms: float = 0.0
    cache_lookup_ms: float = 0.0
    context_build_ms: float = 0.0
    fast_path_ms: float = 0.0
    llm_phase1_ttft_ms: float = 0.0
    llm_phase1_total_ms: float = 0.0
    mcp_tools_ms: float = 0.0
    llm_phase2_ttft_ms: float = 0.0
    llm_phase2_total_ms: float = 0.0
    ttft_ms: float = 0.0
    total_ms: float = 0.0

    def to_server_timing_header(self) -> str:
        """Serializa las métricas de latencia en formato estándar HTTP `Server-Timing` (RFC 6797) para DevTools."""
        parts: List[str] = [
            f"auth;dur={self.auth_ms:.2f}",
            f"security;dur={self.security_ms:.2f}",
            f'cache;dur={self.cache_lookup_ms:.2f};desc="{self.cache_status}"',
        ]
        if self.context_build_ms > 0:
            parts.append(f"context;dur={self.context_build_ms:.2f}")
        if self.fast_path_ms > 0:
            parts.append(f"fastpath;dur={self.fast_path_ms:.2f}")
        if self.llm_phase1_ttft_ms > 0:
            parts.append(f"llm1_ttft;dur={self.llm_phase1_ttft_ms:.2f}")
        if self.llm_phase1_total_ms > 0:
            parts.append(f"llm1;dur={self.llm_phase1_total_ms:.2f}")
        if self.mcp_tools_ms > 0:
            parts.append(f"mcp;dur={self.mcp_tools_ms:.2f}")
        if self.llm_phase2_ttft_ms > 0:
            parts.append(f"llm2_ttft;dur={self.llm_phase2_ttft_ms:.2f}")
        if self.llm_phase2_total_ms > 0:
            parts.append(f"llm2;dur={self.llm_phase2_total_ms:.2f}")
        if self.ttft_ms > 0:
            parts.append(f"ttft;dur={self.ttft_ms:.2f}")
        parts.append(f"total;dur={self.total_ms:.2f}")
        return ", ".join(parts)

    def to_dict(self) -> Dict[str, Any]:
        """Convierte la traza a diccionario redondeado a 2 decimales para payload JSON y eventos SSE `metadata`."""
        return {
            "traceId": self.trace_id,
            "role": self.role,
            "domain": self.domain,
            "cache_status": self.cache_status,
            "tools_sent_count": self.tools_sent_count,
            "gemini_cached_tokens": self.gemini_cached_tokens,
            "gemini_prompt_tokens": self.gemini_prompt_tokens,
            "auth_ms": round(self.auth_ms, 2),
            "security_ms": round(self.security_ms, 2),
            "cache_lookup_ms": round(self.cache_lookup_ms, 2),
            "context_build_ms": round(self.context_build_ms, 2),
            "fast_path_ms": round(self.fast_path_ms, 2),
            "llm_phase1_ttft_ms": round(self.llm_phase1_ttft_ms, 2),
            "llm_phase1_total_ms": round(self.llm_phase1_total_ms, 2),
            "mcp_tools_ms": round(self.mcp_tools_ms, 2),
            "llm_phase2_ttft_ms": round(self.llm_phase2_ttft_ms, 2),
            "llm_phase2_total_ms": round(self.llm_phase2_total_ms, 2),
            "ttft_ms": round(self.ttft_ms, 2),
            "total_ms": round(self.total_ms, 2),
        }


def _percentile(sorted_vals: List[float], pct: float) -> float:
    """Calcula el percentil `pct` (ej. P50, P95) mediante interpolación lineal sobre valores ordenados."""
    if not sorted_vals:
        return 0.0
    if len(sorted_vals) == 1:
        return round(sorted_vals[0], 2)
    idx = (len(sorted_vals) - 1) * (pct / 100.0)
    lo = math.floor(idx)
    hi = math.ceil(idx)
    if lo == hi:
        return round(sorted_vals[lo], 2)
    frac = idx - lo
    return round(sorted_vals[lo] * (1.0 - frac) + sorted_vals[hi] * frac, 2)


class LatencyMetricsCollector:
    """
    Agregador de ventana deslizante (`maxlen=500`) protegido con `threading.Lock` para concurrencia segura.
    Calcula tasa de aciertos en caché semántica, conteos Fast-Path, P50/P95 de TTFT y latencia total.
    """

    def __init__(self, maxlen: int = 500):
        """Inicializa el buffer circular acotado y el lock de sincronización."""
        self._lock = threading.Lock()
        self._samples: Deque[Dict[str, Any]] = deque(maxlen=maxlen)

    def record(self, trace: RequestLatencyTrace) -> None:
        """Registra una traza completada en la ventana deslizante y emite log estructurado de observabilidad."""
        entry = trace.to_dict()
        with self._lock:
            self._samples.append(entry)
        logger.info(
            "LATENCY traceId=%s status=%s domain=%s tools=%d cached_tok=%d prompt_tok=%d "
            "ttft_ms=%.2f total_ms=%.2f auth_ms=%.2f sec_ms=%.2f cache_ms=%.2f ctx_ms=%.2f "
            "fp_ms=%.2f llm1_ms=%.2f mcp_ms=%.2f llm2_ms=%.2f",
            trace.trace_id,
            trace.cache_status,
            trace.domain,
            trace.tools_sent_count,
            trace.gemini_cached_tokens,
            trace.gemini_prompt_tokens,
            trace.ttft_ms,
            trace.total_ms,
            trace.auth_ms,
            trace.security_ms,
            trace.cache_lookup_ms,
            trace.context_build_ms,
            trace.fast_path_ms,
            trace.llm_phase1_total_ms,
            trace.mcp_tools_ms,
            trace.llm_phase2_total_ms,
        )

    def summary(self) -> Dict[str, Any]:
        """Calcula indicadores agregados (hit rate, P50/P95 latencia y TTFT, promedio de herramientas y tokens cacheados)."""
        with self._lock:
            items = list(self._samples)

        total_reqs = len(items)
        if total_reqs == 0:
            return {
                "total_requests": 0,
                "cache_hit_count": 0,
                "cache_hit_rate": 0.0,
                "fast_path_count": 0,
                "avg_ttft_ms": 0.0,
                "p50_ms": 0.0,
                "p95_ms": 0.0,
                "p50_ttft_ms": 0.0,
                "p95_ttft_ms": 0.0,
                "avg_tools_sent": 0.0,
                "total_gemini_cached_tokens": 0,
            }

        totals = sorted(float(x.get("total_ms", 0.0)) for x in items)
        ttfts = sorted(float(x.get("ttft_ms") or x.get("total_ms") or 0.0) for x in items)
        cache_hits = sum(1 for x in items if x.get("cache_status") in ("HIT_EXACT", "HIT_SEMANTIC"))
        fast_paths = sum(1 for x in items if x.get("cache_status") == "FAST_PATH")
        avg_tools = sum(int(x.get("tools_sent_count", 0)) for x in items) / total_reqs
        cached_toks = sum(int(x.get("gemini_cached_tokens", 0)) for x in items)

        return {
            "total_requests": total_reqs,
            "cache_hit_count": cache_hits,
            "cache_hit_rate": round(cache_hits / total_reqs, 4),
            "fast_path_count": fast_paths,
            "avg_ttft_ms": round(sum(ttfts) / total_reqs, 2),
            "p50_ms": _percentile(totals, 50),
            "p95_ms": _percentile(totals, 95),
            "p50_ttft_ms": _percentile(ttfts, 50),
            "p95_ttft_ms": _percentile(ttfts, 95),
            "avg_tools_sent": round(avg_tools, 2),
            "total_gemini_cached_tokens": cached_toks,
        }

    def reset(self) -> None:
        """Limpia todas las muestras almacenadas (útil para reiniciar mediciones entre pruebas)."""
        with self._lock:
            self._samples.clear()


# Singleton global consultado por `/healthz` y `/api/metrics/latency`
metrics_collector = LatencyMetricsCollector()
