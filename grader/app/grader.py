"""Grading engines: the real LLM grader and an offline stub with the same interface."""

import asyncio
import logging
import random
import re
from typing import Protocol

from pydantic import ValidationError

from . import prompts
from .config import Settings
from .errors import Deadline, GradingError
from .providers import ProviderRouter
from .scoring import weighted_overall
from .schemas import (
    DimensionKey,
    DimensionScore,
    DraftRequest,
    DraftResponse,
    LLMDraft,
    Rubric,
    GradeRequest,
    GradeResponse,
    ImproveRequest,
    ImproveResponse,
    LLMGrade,
    Usage,
)

log = logging.getLogger("grader")

# Don't start a second attempt at valid JSON unless there's real time left for it.
MIN_SECONDS_FOR_REPAIR = 15.0


class Grader(Protocol):
    async def grade(self, req: GradeRequest, deadline: Deadline) -> GradeResponse: ...

    async def improve(self, req: ImproveRequest, deadline: Deadline) -> ImproveResponse: ...

    async def draft(self, req: DraftRequest, deadline: Deadline) -> DraftResponse: ...


def _draft_response(draft: LLMDraft, allowed: list[str], model: str, usage: Usage) -> DraftResponse:
    """Keep only tags from the vocabulary (Spring's foreign key would reject any other)."""
    allowed_set = set(allowed)
    tags = list(dict.fromkeys(t.strip().lower() for t in draft.tags if t.strip().lower() in allowed_set))
    if not tags:
        raise ValueError(f"no tag from allowed_tags (got {draft.tags})")
    r = draft.rubric
    return DraftResponse(
        title=draft.title.strip(),
        prompt=draft.prompt.strip(),
        rubric=Rubric(must_have=r.must_have, tradeoffs=r.tradeoffs, red_flags=r.red_flags,
                      expectations=r.expectations.strip(), weights=r.weights),
        tags=tags,
        model=model,
        prompt_version=prompts.DRAFT_PROMPT_VERSION,
        usage=usage,
    )


def improvement_kind(overall: float, rewrite_below: float) -> str:
    # Gate on the score, not on the model's opinion: models almost always claim they can improve.
    return "FULL_REWRITE" if overall < rewrite_below else "STAFF_ADDITIONS"


class LLMGrader:
    """
    /grade and /improve are separate calls so a failed improvement never throws away a finished grade.
    Consistency comes from a fixed rubric, fixed dimensions and schema validation, plus temperature 0 where the
    provider still honours it (Groq). Gemini has no such setting any more, so repeated scores can differ.
    """

    def __init__(self, settings: Settings, router: ProviderRouter):
        self.settings = settings
        self.router = router

    async def grade(self, req: GradeRequest, deadline: Deadline) -> GradeResponse:
        usage = Usage()
        user = prompts.build_grading_message(req)
        last_error: Exception | None = None
        for attempt in (1, 2):  # one repair attempt if the model's JSON fails validation
            result = await self.router.complete(prompts.GRADER_SYSTEM, user, json_mode=True, deadline=deadline)
            usage.add(result.input_tokens, result.output_tokens)
            try:
                grade = LLMGrade.model_validate(prompts.extract_json(result.text))
            except (ValidationError, ValueError) as e:
                log.warning("grade failed validation (attempt %d, %s): %s", attempt, result.model, str(e)[:300])
                last_error = e
                if deadline.remaining() < MIN_SECONDS_FOR_REPAIR:
                    break
                continue
            return GradeResponse(
                dimensions=grade.dimensions,
                strengths=grade.strengths,
                gaps=grade.gaps,
                model=result.model,
                prompt_version=prompts.PROMPT_VERSION,
                usage=usage,
                overall=grade.overall(req.rubric.weights),
            )
        raise GradingError("INVALID_MODEL_OUTPUT", f"model output failed validation: {str(last_error)[:200]}")

    async def improve(self, req: ImproveRequest, deadline: Deadline) -> ImproveResponse:
        kind = improvement_kind(req.overall, self.settings.rewrite_below)
        system = prompts.REWRITE_SYSTEM if kind == "FULL_REWRITE" else prompts.ADDITIONS_SYSTEM
        result = await self.router.complete(system, prompts.build_improvement_message(req),
                                            json_mode=False, deadline=deadline)
        usage = Usage()
        usage.add(result.input_tokens, result.output_tokens)
        text = result.text.strip()
        common = dict(model=result.model, prompt_version=prompts.PROMPT_VERSION, usage=usage)
        if kind == "STAFF_ADDITIONS" and (not text or text.startswith(prompts.NO_IMPROVEMENT)):
            return ImproveResponse(kind="NONE", content=None, **common)
        if not text:
            raise GradingError("INVALID_MODEL_OUTPUT", "model returned an empty improvement")
        return ImproveResponse(kind=kind, content=text, **common)


    async def draft(self, req: DraftRequest, deadline: Deadline) -> DraftResponse:
        usage = Usage()
        user = prompts.build_draft_message(req)
        last_error: Exception | None = None
        for attempt in (1, 2):  # one repair attempt, as for grades
            result = await self.router.complete(prompts.DRAFT_SYSTEM, user, json_mode=True, deadline=deadline)
            usage.add(result.input_tokens, result.output_tokens)
            try:
                draft = LLMDraft.model_validate(prompts.extract_json(result.text))
                return _draft_response(draft, req.allowed_tags, result.model, usage)
            except (ValidationError, ValueError) as e:
                log.warning("draft failed validation (attempt %d, %s): %s", attempt, result.model, str(e)[:300])
                last_error = e
                if deadline.remaining() < MIN_SECONDS_FOR_REPAIR:
                    break
        raise GradingError("INVALID_MODEL_OUTPUT", f"drafted problem failed validation: {str(last_error)[:200]}")


class StubGrader:
    """
    Offline grader for developing the Spring app without spending any quota.
    Deterministic scores (rubric keyword coverage). STUB_FAIL_RATE and STUB_DELAY_S inject faults,
    so you can watch the job queue retry, back off, and dead-letter without touching a real API.
    """

    _WORD = re.compile(r"[a-z0-9]+")

    def __init__(self, settings: Settings):
        self.settings = settings

    async def _maybe_fail(self, deadline: Deadline) -> None:
        if self.settings.stub_delay_s:
            delay = self.settings.stub_delay_s
            if delay > deadline.remaining():
                await asyncio.sleep(max(deadline.remaining(), 0))
                raise GradingError("DEADLINE_EXCEEDED", "stub delay exceeded the caller's budget")
            await asyncio.sleep(delay)
        if random.random() < self.settings.stub_fail_rate:
            raise GradingError("UPSTREAM_UNAVAILABLE", "[stub] simulated provider outage", retry_after_s=2)

    def _coverage(self, req: GradeRequest) -> float:
        answer_words = set(self._WORD.findall(req.answer.lower()))
        hits = 0
        for item in req.rubric.must_have:
            words = [w for w in self._WORD.findall(item.lower()) if len(w) > 3]
            if words and sum(w in answer_words for w in words) / len(words) >= 0.4:
                hits += 1
        return hits / max(len(req.rubric.must_have), 1)

    async def grade(self, req: GradeRequest, deadline: Deadline) -> GradeResponse:
        await self._maybe_fail(deadline)
        coverage = self._coverage(req)
        base = min(10, round(2 + coverage * 8))
        dims = [
            DimensionScore(key=k, score=max(0, min(10, base + offset)), comment=f"[stub] coverage {coverage:.0%}")
            for k, offset in zip(DimensionKey, (1, 0, 0, -1, -1, -1))
        ]
        return GradeResponse(
            dimensions=dims,
            strengths=["[stub] Answer received and parsed"],
            gaps=[f"[stub] Consider: {m}" for m in req.rubric.must_have[:3]],
            model="stub",
            prompt_version=prompts.PROMPT_VERSION,
            usage=Usage(),
            overall=weighted_overall({d.key.value: d.score for d in dims}, req.rubric.weights),
        )

    async def improve(self, req: ImproveRequest, deadline: Deadline) -> ImproveResponse:
        await self._maybe_fail(deadline)
        return ImproveResponse(
            kind=improvement_kind(req.overall, self.settings.rewrite_below),
            content="## [stub] Improved answer\n\n- Keep the good parts of your design.\n- Add the missing pieces named in the gaps.",
            model="stub",
            prompt_version=prompts.PROMPT_VERSION,
            usage=Usage(),
        )

    async def draft(self, req: DraftRequest, deadline: Deadline) -> DraftResponse:
        await self._maybe_fail(deadline)
        topic = req.topic.strip()
        draft = LLMDraft.model_validate({
            "title": f"[stub] Design {topic}"[:200],
            "prompt": (f"## Scenario\n\n[stub] Design {topic} for 1M daily users at {req.level.lower()} level.\n\n"
                       "## Task\n\nDescribe the requirements, architecture, data model, scaling plan and failure modes."),
            "tags": req.allowed_tags[:1],
            "rubric": {
                "must_have": [f"[stub] Clear requirements for {topic}"[:300], "[stub] A data model with keys",
                              "[stub] A caching or scaling plan"],
                "tradeoffs": ["[stub] SQL vs NoSQL"],
                "red_flags": ["[stub] No data model"],
                "expectations": "[stub] A coherent end-to-end design at the stated level.",
                "weights": {k.value: 3 for k in DimensionKey},
            },
        })
        return _draft_response(draft, req.allowed_tags, "stub", Usage())
