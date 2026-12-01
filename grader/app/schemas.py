"""Wire contract with the Spring app. Mirrors GradeRequest.java / GradeResult.java / ImproveRequest.java."""

from typing import Literal

from pydantic import BaseModel, Field, field_validator

from .contract import DIMENSION_DESCRIPTIONS, DimensionKey
from .scoring import validate_weights, weighted_overall

__all__ = ["DIMENSION_DESCRIPTIONS", "DimensionKey"]

Category = Literal["DBMS", "SDE", "AI_ENGINEERING", "AI_SECURITY"]
LevelName = Literal["LEARNER", "EXPERIENCED", "SENIOR"]
ImprovementKind = Literal["FULL_REWRITE", "STAFF_ADDITIONS", "NONE"]


# ---------- requests ----------

class Rubric(BaseModel):
    must_have: list[str]
    tradeoffs: list[str]
    red_flags: list[str]
    expectations: str
    # Contract v3: per-dimension importance (integers 0-5). None = every dimension counts equally,
    # which is what attempts graded before weights existed were scored with.
    weights: dict[str, int] | None = None

    @field_validator("weights", mode="before")
    @classmethod
    def check_weights(cls, v):
        return None if v is None else validate_weights(v)


class GradeRequest(BaseModel):
    problem_title: str
    problem_prompt: str
    category: Category
    level: LevelName
    rubric: Rubric
    answer: str = Field(min_length=1, max_length=12_000)


class ImproveRequest(BaseModel):
    problem_title: str
    problem_prompt: str
    level: LevelName
    answer: str = Field(min_length=1, max_length=12_000)
    gaps: list[str]
    overall: float = Field(ge=0, le=10)  # Spring's authoritative score decides the improvement kind


class DraftRequest(BaseModel):
    """/draft-problem: write a new problem on a topic. Mirrors DraftProblemRequest.java."""
    category: Category
    level: LevelName
    topic: str = Field(min_length=3, max_length=200)
    # The controlled tag vocabulary: the model may only pick from these.
    allowed_tags: list[str] = Field(min_length=1, max_length=100)
    # Recent titles in the category, so the model doesn't write the same problem again.
    avoid_titles: list[str] = Field(default_factory=list, max_length=100)


# ---------- LLM output (validated before we trust it) ----------

def _clip(items: list[str], n: int, width: int = 400) -> list[str]:
    return [str(i)[:width] for i in items][:n]


class DimensionScore(BaseModel):
    key: DimensionKey
    score: int = Field(ge=0, le=10)
    comment: str = Field(min_length=1)

    @field_validator("comment")
    @classmethod
    def clip_comment(cls, v: str) -> str:
        return v[:600]


class LLMGrade(BaseModel):
    dimensions: list[DimensionScore]
    strengths: list[str]
    gaps: list[str]

    @field_validator("dimensions")
    @classmethod
    def exactly_one_per_dimension(cls, v: list[DimensionScore]) -> list[DimensionScore]:
        keys = sorted(d.key.value for d in v)
        if keys != sorted(k.value for k in DimensionKey):
            raise ValueError(f"expected each dimension exactly once, got {keys}")
        return v

    # Over-long lists are trimmed rather than rejected: a retry costs quota for no gain in correctness.
    @field_validator("strengths")
    @classmethod
    def clip_strengths(cls, v: list[str]) -> list[str]:
        return _clip(v, 8)

    @field_validator("gaps")
    @classmethod
    def clip_gaps(cls, v: list[str]) -> list[str]:
        return _clip(v, 10)

    def overall(self, weights: dict[str, int] | None = None) -> float:
        return weighted_overall({d.key.value: d.score for d in self.dimensions}, weights)


def _items(v: list[str], lo: int, hi: int, name: str) -> list[str]:
    items = [str(i).strip() for i in v if str(i).strip()]
    if not lo <= len(items) <= hi:
        raise ValueError(f"{name}: expected {lo}-{hi} items, got {len(items)}")
    if any(not 3 <= len(i) <= 300 for i in items):
        raise ValueError(f"{name}: each item must be 3-300 characters")
    return items


class LLMDraftRubric(BaseModel):
    must_have: list[str]
    tradeoffs: list[str]
    red_flags: list[str]
    expectations: str = Field(min_length=20, max_length=1000)
    weights: dict[str, int]

    # Same limits as Spring's ProblemValidator, so a draft that passes here also passes there.
    @field_validator("must_have")
    @classmethod
    def check_must_have(cls, v):
        return _items(v, 3, 12, "must_have")

    @field_validator("tradeoffs")
    @classmethod
    def check_tradeoffs(cls, v):
        return _items(v, 1, 10, "tradeoffs")

    @field_validator("red_flags")
    @classmethod
    def check_red_flags(cls, v):
        return _items(v, 1, 10, "red_flags")

    @field_validator("weights", mode="before")
    @classmethod
    def check_weights(cls, v):
        return validate_weights(v)


class LLMDraft(BaseModel):
    title: str = Field(min_length=5, max_length=200)
    prompt: str = Field(min_length=80, max_length=8000)
    tags: list[str] = Field(min_length=1)
    rubric: LLMDraftRubric

    @field_validator("tags")
    @classmethod
    def clip_tags(cls, v: list[str]) -> list[str]:
        return [str(t) for t in v][:6]  # trimmed, not rejected: too many tags isn't worth a retry


# ---------- responses ----------

class Usage(BaseModel):
    input_tokens: int = 0
    output_tokens: int = 0
    calls: int = 0

    def add(self, input_tokens: int, output_tokens: int) -> None:
        self.input_tokens += input_tokens
        self.output_tokens += output_tokens
        self.calls += 1


class GradeResponse(BaseModel):
    dimensions: list[DimensionScore]
    strengths: list[str]
    gaps: list[str]
    model: str
    prompt_version: str
    usage: Usage
    # Informational only; Spring recomputes the authoritative overall score.
    overall: float


class ImproveResponse(BaseModel):
    kind: ImprovementKind
    content: str | None = None
    model: str
    prompt_version: str
    usage: Usage


class DraftResponse(BaseModel):
    title: str
    prompt: str
    rubric: Rubric
    tags: list[str]
    model: str
    prompt_version: str
    usage: Usage
