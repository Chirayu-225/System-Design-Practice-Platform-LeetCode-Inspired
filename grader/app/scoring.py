"""
Overall score = weighted mean of the six dimension scores (rule and test vectors in grading-contract.json).

Spring's GradeValidator.overall is the authoritative copy; this one must give the identical number, so
it uses exact decimals and half-up rounding like Java's BigDecimal (Python's round() is half-even and
would turn 7.25 into 7.2 where Java says 7.3).
"""

from decimal import ROUND_HALF_UP, Decimal
from typing import Mapping

from .contract import WEIGHTING, DimensionKey

MIN_WEIGHT: int = WEIGHTING["minWeight"]
MAX_WEIGHT: int = WEIGHTING["maxWeight"]
KEYS: tuple[str, ...] = tuple(k.value for k in DimensionKey)


def validate_weights(weights: Mapping[str, int]) -> dict[str, int]:
    """Every dimension exactly once, integer MIN..MAX, at least one above zero. Raises ValueError."""
    keys = {str(getattr(k, "value", k)) for k in weights}
    if keys != set(KEYS):
        raise ValueError(f"weights must name each dimension exactly once {sorted(KEYS)}, got {sorted(keys)}")
    out = {}
    for k, w in weights.items():
        key = str(getattr(k, "value", k))
        if isinstance(w, bool) or not isinstance(w, int) or not MIN_WEIGHT <= w <= MAX_WEIGHT:
            raise ValueError(f"weight for {key} must be an integer {MIN_WEIGHT}-{MAX_WEIGHT}, got {w!r}")
        out[key] = w
    if sum(out.values()) == 0:
        raise ValueError("at least one weight must be above zero")
    return out


def weighted_overall(scores: Mapping[str, int], weights: Mapping[str, int] | None) -> float:
    w = validate_weights(weights) if weights else {k: 1 for k in KEYS}
    num = sum(w[k] * scores[k] for k in KEYS)
    return float((Decimal(num) / Decimal(sum(w.values()))).quantize(Decimal("0.1"), rounding=ROUND_HALF_UP))
