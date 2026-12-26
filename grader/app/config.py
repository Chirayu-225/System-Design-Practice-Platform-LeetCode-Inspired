import logging
import os
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path

from dotenv import dotenv_values, load_dotenv

ROOT = Path(__file__).resolve().parents[2]
ENV_FILE = ROOT / ".env"

# Settings where a silent override is dangerous: a stale key or token in the OS environment
# makes every call fail with PROVIDER_CONFIG or INVALID_TOKEN, and nothing says why.
WATCHED = ("GEMINI_API_KEY", "GROQ_API_KEY", "GRADER_TOKEN", "LLM_PROVIDERS", "GEMINI_MODEL", "GROQ_MODEL")


def find_env_overrides(file_values: dict, environ: dict) -> list[str]:
    """Names (never values) of watched settings whose OS value differs from the one in .env."""
    return sorted(
        name for name in WATCHED
        if file_values.get(name) and environ.get(name) is not None
        and environ[name].strip() != file_values[name].strip()
    )


# Must be computed BEFORE load_dotenv, which copies .env into os.environ for unset names.
ENV_OVERRIDES = find_env_overrides(dotenv_values(ENV_FILE) if ENV_FILE.exists() else {}, dict(os.environ))

# One .env at the project root, shared with the Spring app. Real environment variables win over the
# file (the usual convention, so a deployment can override a file), but we warn when that happens.
load_dotenv(ENV_FILE, override=False)

log = logging.getLogger("grader")

WEAK_TOKENS = {"", "dev-secret-change-me", "change-me", "changeme", "secret"}
KNOWN_PROVIDERS = ("gemini", "groq")


@dataclass(frozen=True)
class Settings:
    grader_token: str
    mode: str  # "llm" | "stub"
    providers: tuple[str, ...]  # failover order, only those with a key
    gemini_api_key: str
    gemini_model: str
    groq_api_key: str
    groq_model: str
    rewrite_below: float
    call_timeout_s: float  # cap for a single provider call
    max_concurrency: int  # bulkhead: simultaneous LLM calls from this process
    default_timeout_ms: int  # used only if the caller sends no X-Timeout-Ms
    stub_fail_rate: float  # stub mode: probability of a simulated outage (for testing retries)
    stub_delay_s: float  # stub mode: simulated latency
    env_overrides: tuple[str, ...] = ()  # names of .env settings overridden by the OS environment


def _env(name: str, default: str = "") -> str:
    return os.getenv(name, default).strip()


def validate_token(token: str) -> str:
    if token in WEAK_TOKENS or len(token) < 16:
        raise RuntimeError(
            "GRADER_TOKEN is missing or weak. Set a random value of 16+ characters in the .env file "
            "at the project root (run.cmd generates one on first run)."
        )
    return token


@lru_cache
def get_settings() -> Settings:
    for name in ENV_OVERRIDES:
        log.warning(
            "%s is set in the Windows/OS environment with a DIFFERENT value than in .env, and the OS value "
            "wins. If grading fails with PROVIDER_CONFIG or INVALID_TOKEN, delete the OS variable "
            "(reg delete HKCU\\Environment /v %s /f) and open a new terminal.", name, name)
    mode = _env("GRADER_MODE", "llm").lower()
    if mode not in ("llm", "stub"):
        raise RuntimeError(f"GRADER_MODE must be 'llm' or 'stub', got {mode!r}")

    gemini_key, groq_key = _env("GEMINI_API_KEY"), _env("GROQ_API_KEY")
    wanted = [p.strip().lower() for p in _env("LLM_PROVIDERS", "gemini,groq").split(",") if p.strip()]
    unknown = set(wanted) - set(KNOWN_PROVIDERS)
    if unknown:
        raise RuntimeError(f"LLM_PROVIDERS has unknown entries {sorted(unknown)}; use {KNOWN_PROVIDERS}")
    keys = {"gemini": gemini_key, "groq": groq_key}
    providers = tuple(p for p in wanted if keys[p])
    if mode == "llm":
        for p in wanted:
            if not keys[p]:
                log.warning("%s is listed in LLM_PROVIDERS but has no API key; skipping it", p)
        if not providers:
            raise RuntimeError(
                "GRADER_MODE=llm but no provider has an API key. Set GEMINI_API_KEY and/or GROQ_API_KEY "
                "in the .env file at the project root, or use GRADER_MODE=stub."
            )

    return Settings(
        grader_token=validate_token(_env("GRADER_TOKEN")),
        mode=mode,
        providers=providers,
        gemini_api_key=gemini_key,
        gemini_model=_env("GEMINI_MODEL", "gemini-3.5-flash-lite"),
        groq_api_key=groq_key,
        groq_model=_env("GROQ_MODEL", "openai/gpt-oss-120b"),
        rewrite_below=float(_env("REWRITE_BELOW", "8.0")),
        call_timeout_s=float(_env("LLM_CALL_TIMEOUT_S", "45")),
        max_concurrency=int(_env("GRADER_MAX_CONCURRENCY", "2")),
        default_timeout_ms=int(_env("GRADER_DEFAULT_TIMEOUT_MS", "90000")),
        stub_fail_rate=float(_env("STUB_FAIL_RATE", "0")),
        stub_delay_s=float(_env("STUB_DELAY_S", "0")),
        env_overrides=tuple(ENV_OVERRIDES),
    )
