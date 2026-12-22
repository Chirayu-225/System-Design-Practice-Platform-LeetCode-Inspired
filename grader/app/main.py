import asyncio
import contextvars
import logging
import secrets
import time
from contextlib import asynccontextmanager

import httpx
from fastapi import Depends, FastAPI, Header, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from .config import Settings, get_settings
from .contract import CONTRACT_VERSION
from .errors import Deadline, GradingError
from .grader import Grader, LLMGrader, StubGrader
from .providers import build_router
from .schemas import DraftRequest, DraftResponse, GradeRequest, GradeResponse, ImproveRequest, ImproveResponse

# ---------- logging with a correlation id (X-Request-Id from Spring: attempt-<id>-job-<id>-try-<n>) ----------

request_id: contextvars.ContextVar[str] = contextvars.ContextVar("request_id", default="-")


class _RequestIdFilter(logging.Filter):
    def filter(self, record: logging.LogRecord) -> bool:
        record.request_id = request_id.get()
        return True


_handler = logging.StreamHandler()
_handler.addFilter(_RequestIdFilter())
_handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s [%(request_id)s] %(name)s: %(message)s"))
logging.basicConfig(level=logging.INFO, handlers=[_handler], force=True)
log = logging.getLogger("grader")

MAX_TIMEOUT_MS = 300_000
SAFETY_MARGIN_S = 1.0  # finish slightly before the caller gives up, so our answer isn't wasted


@asynccontextmanager
async def lifespan(app: FastAPI):
    settings = get_settings()  # fails fast on a weak token or missing keys
    async with httpx.AsyncClient() as client:
        if settings.mode == "stub":
            app.state.grader = StubGrader(settings)
        else:
            app.state.grader = LLMGrader(settings, build_router(settings, client))
        log.info("grader started: mode=%s providers=%s contract=v%d",
                 settings.mode, ",".join(settings.providers) or "-", CONTRACT_VERSION)
        yield


# No /docs or /openapi.json: a hosted grader is reachable from the internet and only Spring calls it.
app = FastAPI(title="ScaleIT grader", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)


@app.middleware("http")
async def correlate(request: Request, call_next):
    token = request_id.set(request.headers.get("x-request-id", "-"))
    start = time.perf_counter()
    try:
        response = await call_next(request)
        log.info("%s %s -> %d in %.0f ms", request.method, request.url.path, response.status_code,
                 (time.perf_counter() - start) * 1000)
        return response
    finally:
        request_id.reset(token)


@app.exception_handler(GradingError)
async def grading_error(_: Request, e: GradingError) -> JSONResponse:
    log.warning("request failed: %s", e)
    headers = {"Retry-After": str(int(e.retry_after_s + 0.999))} if e.retry_after_s else None
    return JSONResponse(status_code=e.status, content=e.body(), headers=headers)


@app.exception_handler(RequestValidationError)
async def invalid_request(_: Request, e: RequestValidationError) -> JSONResponse:
    err = GradingError("INVALID_REQUEST", str(e.errors()[:3]))
    return JSONResponse(status_code=err.status, content=err.body())


@app.exception_handler(Exception)
async def unexpected(_: Request, e: Exception) -> JSONResponse:
    log.exception("unexpected error")
    err = GradingError("INTERNAL", type(e).__name__)
    return JSONResponse(status_code=err.status, content=err.body())


# ---------- dependencies ----------

def require_token(x_grader_token: str | None = Header(default=None),
                  settings: Settings = Depends(get_settings)) -> None:
    # Constant-time comparison: don't leak the token through response timing.
    if x_grader_token is None or not secrets.compare_digest(x_grader_token, settings.grader_token):
        raise GradingError("INVALID_TOKEN", "invalid grader token")


def require_contract(x_contract_version: int | None = Header(default=None)) -> None:
    if x_contract_version != CONTRACT_VERSION:
        raise GradingError("CONTRACT_MISMATCH",
                           f"caller speaks contract v{x_contract_version}, grader speaks v{CONTRACT_VERSION}")


def caller_deadline(x_timeout_ms: int | None = Header(default=None),
                    settings: Settings = Depends(get_settings)) -> Deadline:
    ms = min(x_timeout_ms or settings.default_timeout_ms, MAX_TIMEOUT_MS)
    return Deadline(ms / 1000 - SAFETY_MARGIN_S)


def get_grader(request: Request) -> Grader:
    return request.app.state.grader


GUARDS = [Depends(require_token), Depends(require_contract)]


async def _within(deadline: Deadline, coro):
    """Hard stop at the deadline: no work (or quota) is spent after the caller has given up."""
    try:
        async with asyncio.timeout(max(deadline.remaining(), 0.1)):
            return await coro
    except TimeoutError as e:
        raise GradingError("DEADLINE_EXCEEDED", "grading ran past the caller's deadline") from e


# ---------- endpoints ----------

@app.get("/health")
async def health(settings: Settings = Depends(get_settings)) -> dict:
    # env_overrides lists names only, so it is safe to show in Spring's /actuator/health.
    return {"status": "ok", "mode": settings.mode, "providers": list(settings.providers),
            "contract_version": CONTRACT_VERSION, "env_overrides": list(settings.env_overrides)}


@app.post("/grade", response_model=GradeResponse, dependencies=GUARDS)
async def grade(req: GradeRequest, deadline: Deadline = Depends(caller_deadline),
                grader: Grader = Depends(get_grader)) -> GradeResponse:
    result = await _within(deadline, grader.grade(req, deadline))
    log.info("graded %s/%s overall=%.1f model=%s tokens=%d/%d", req.category, req.level, result.overall,
             result.model, result.usage.input_tokens, result.usage.output_tokens)
    return result


@app.post("/improve", response_model=ImproveResponse, dependencies=GUARDS)
async def improve(req: ImproveRequest, deadline: Deadline = Depends(caller_deadline),
                  grader: Grader = Depends(get_grader)) -> ImproveResponse:
    result = await _within(deadline, grader.improve(req, deadline))
    log.info("improvement kind=%s model=%s", result.kind, result.model)
    return result


@app.post("/draft-problem", response_model=DraftResponse, dependencies=GUARDS)
async def draft_problem(req: DraftRequest, deadline: Deadline = Depends(caller_deadline),
                        grader: Grader = Depends(get_grader)) -> DraftResponse:
    """Writes a new problem and rubric for the admin generator. Spring validates it again before saving."""
    result = await _within(deadline, grader.draft(req, deadline))
    log.info("drafted %s/%s problem %r tags=%s model=%s", req.category, req.level, result.title[:80], result.tags,
             result.model)
    return result
