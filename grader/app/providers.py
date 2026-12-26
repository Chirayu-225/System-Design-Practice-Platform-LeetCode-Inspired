"""
LLM providers behind one interface, plus a router that fails over between them.

Retry ownership: this layer does NOT retry the same provider. The Spring job queue owns retries
(with backoff), so a failure here is never multiplied by a second, hidden retry loop.
The router only fails over to a *different* provider within the caller's deadline.
"""

import asyncio
import logging
import re
import time
from dataclasses import dataclass
from typing import Protocol

import httpx

from .errors import Deadline, GradingError

log = logging.getLogger("grader.providers")


@dataclass
class LLMResult:
    text: str
    model: str  # "provider/model", stored on the attempt for auditability
    input_tokens: int
    output_tokens: int


class Provider(Protocol):
    name: str

    async def complete(self, system: str, user: str, *, json_mode: bool, timeout: float) -> LLMResult: ...


def _answered_by(provider: str, configured: str, reported: str | None) -> str:
    """
    "provider/model" of the model that really answered. A provider may route a retired model name to another
    model without an error, so the configured name alone would make the stored record untrue.
    """
    actual = (reported or configured).removeprefix("models/")
    # "name-001" is a dated release of "name"; anything else is another model.
    if not re.fullmatch(re.escape(configured) + r"(-\d+)*", actual):
        log.warning("%s: model %s answered instead of the configured %s; scores may differ. Check the model setting.",
                    provider, actual[:80], configured)
    return f"{provider}/{actual}"[:80]  # attempt.grade_model holds 80 characters


def _retry_after(resp: httpx.Response) -> float | None:
    header = resp.headers.get("retry-after")
    if header:
        try:
            return float(header)
        except ValueError:
            pass
    # Gemini puts it in the error body: "retryDelay": "23s"
    m = re.search(r'"retryDelay"\s*:\s*"(\d+(?:\.\d+)?)s"', resp.text or "")
    return float(m.group(1)) if m else None


def _snippet(resp: httpx.Response, limit: int = 200) -> str:
    """First part of the provider's error body, flattened to one line. Error bodies carry the real reason
    (quota name, 'request too large', bad model); the status code alone often does not."""
    text = " ".join((resp.text or "").split())
    return text[:limit] + ("..." if len(text) > limit else "")


def _raise_for_status(resp: httpx.Response, provider: str) -> None:
    s = resp.status_code
    if s < 400:
        return
    detail = _snippet(resp)
    if s in (400, 401, 403, 404):
        # Bad key, wrong model name, or a malformed request: retrying won't fix configuration.
        raise GradingError("PROVIDER_CONFIG",
                           f"{provider} rejected the request ({s}). Check the API key and model name. {detail}")
    if s == 429:
        raise GradingError("UPSTREAM_RATE_LIMITED", f"{provider} rate limit hit (429). {detail}",
                           retry_after_s=_retry_after(resp))
    raise GradingError("UPSTREAM_UNAVAILABLE", f"{provider} returned {s}. {detail}", retry_after_s=_retry_after(resp))


async def _post(client: httpx.AsyncClient, provider: str, url: str, *, headers: dict, body: dict,
                timeout: float) -> dict:
    try:
        resp = await client.post(url, headers=headers, json=body, timeout=timeout)
    except httpx.TimeoutException as e:
        raise GradingError("UPSTREAM_UNAVAILABLE", f"{provider} timed out after {timeout:.0f}s") from e
    except httpx.TransportError as e:
        raise GradingError("UPSTREAM_UNAVAILABLE", f"{provider} unreachable: {type(e).__name__} {e}".strip()) from e
    _raise_for_status(resp, provider)
    try:
        return resp.json()
    except ValueError as e:
        raise GradingError("UPSTREAM_UNAVAILABLE",
                           f"{provider} returned {resp.status_code} with a non-JSON body. {_snippet(resp)}") from e


class GeminiProvider:
    name = "gemini"
    BASE = "https://generativelanguage.googleapis.com/v1beta/models"

    def __init__(self, api_key: str, model: str, client: httpx.AsyncClient):
        self.api_key, self.model, self.client = api_key, model, client

    async def complete(self, system: str, user: str, *, json_mode: bool, timeout: float) -> LLMResult:
        # No temperature: Gemini 3.5 and later ignore it, and Google says future models may refuse it.
        config: dict = {"maxOutputTokens": 8192}
        if json_mode:
            config["responseMimeType"] = "application/json"
        data = await _post(
            self.client, self.name, f"{self.BASE}/{self.model}:generateContent",
            headers={"x-goog-api-key": self.api_key},
            body={
                "systemInstruction": {"parts": [{"text": system}]},
                "contents": [{"role": "user", "parts": [{"text": user}]}],
                "generationConfig": config,
            },
            timeout=timeout,
        )
        if data.get("promptFeedback", {}).get("blockReason"):
            raise GradingError("INVALID_MODEL_OUTPUT", f"gemini blocked the prompt: {data['promptFeedback']['blockReason']}")
        candidates = data.get("candidates") or []
        parts = (candidates[0].get("content") or {}).get("parts", []) if candidates else []
        text = "".join(p.get("text", "") for p in parts if not p.get("thought"))
        usage = data.get("usageMetadata", {})
        return LLMResult(text=text, model=_answered_by(self.name, self.model, data.get("modelVersion")),
                         input_tokens=usage.get("promptTokenCount", 0),
                         output_tokens=usage.get("candidatesTokenCount", 0) + usage.get("thoughtsTokenCount", 0))


class GroqProvider:
    name = "groq"
    URL = "https://api.groq.com/openai/v1/chat/completions"

    def __init__(self, api_key: str, model: str, client: httpx.AsyncClient):
        self.api_key, self.model, self.client = api_key, model, client

    async def complete(self, system: str, user: str, *, json_mode: bool, timeout: float) -> LLMResult:
        body: dict = {
            "model": self.model,
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
            "temperature": 0,
            "max_tokens": 4096,
        }
        if json_mode:
            body["response_format"] = {"type": "json_object"}
        data = await _post(self.client, self.name, self.URL,
                           headers={"Authorization": f"Bearer {self.api_key}"}, body=body, timeout=timeout)
        choices = data.get("choices") or []
        text = (choices[0].get("message") or {}).get("content") or "" if choices else ""
        usage = data.get("usage", {})
        return LLMResult(text=text, model=_answered_by(self.name, self.model, data.get("model")),
                         input_tokens=usage.get("prompt_tokens", 0),
                         output_tokens=usage.get("completion_tokens", 0))


# Failures where trying the *other* provider can help.
FAILOVER_CODES = {"UPSTREAM_RATE_LIMITED", "UPSTREAM_UNAVAILABLE", "PROVIDER_CONFIG"}


class ProviderRouter:
    """
    Tries providers in order. A provider that answered 429 is skipped until its Retry-After passes
    (a minimal circuit breaker), so we stop hammering a quota we already know is exhausted.
    A semaphore bounds concurrent calls (bulkhead) so a burst can't burn the free-tier limit at once.
    """

    def __init__(self, providers: list[Provider], call_timeout_s: float, max_concurrency: int):
        if not providers:
            raise ValueError("at least one provider is required")
        self.providers = providers
        self.call_timeout_s = call_timeout_s
        self._sem = asyncio.Semaphore(max_concurrency)
        self._cool_until: dict[str, float] = {}

    def _cooling(self, p: Provider) -> float:
        return max(0.0, self._cool_until.get(p.name, 0.0) - time.monotonic())

    async def complete(self, system: str, user: str, *, json_mode: bool, deadline: Deadline) -> LLMResult:
        last: GradingError | None = None
        async with self._sem:
            for i, p in enumerate(self.providers):
                wait = self._cooling(p)
                if wait > 0:
                    last = GradingError("UPSTREAM_RATE_LIMITED", f"{p.name} cooling down", retry_after_s=wait)
                    continue
                try:
                    return await p.complete(system, user, json_mode=json_mode,
                                            timeout=deadline.budget(self.call_timeout_s))
                except GradingError as e:
                    if e.code == "UPSTREAM_RATE_LIMITED":
                        self._cool_until[p.name] = time.monotonic() + (e.retry_after_s or 30.0)
                    if e.code not in FAILOVER_CODES:
                        raise
                    more = i < len(self.providers) - 1
                    log.warning("provider %s failed: %s%s", p.name, e,
                                "; trying next provider" if more else "; no more providers")
                    last = e
        assert last is not None
        if last.code == "UPSTREAM_RATE_LIMITED":
            # Tell the caller the soonest moment any provider frees up.
            waits = [w for w in (self._cooling(p) for p in self.providers) if w > 0]
            last.retry_after_s = min(waits) if waits else last.retry_after_s
        raise last


def build_router(settings, client: httpx.AsyncClient) -> ProviderRouter:
    factories = {
        "gemini": lambda: GeminiProvider(settings.gemini_api_key, settings.gemini_model, client),
        "groq": lambda: GroqProvider(settings.groq_api_key, settings.groq_model, client),
    }
    return ProviderRouter([factories[name]() for name in settings.providers],
                          settings.call_timeout_s, settings.max_concurrency)
