"""
Loads contract/grading-contract.json, the single source of truth shared with the Spring app.
Spring verifies its own enums against the same file at startup, so the two sides can't drift.
"""

import json
from enum import Enum
from pathlib import Path

CONTRACT_PATH = Path(__file__).resolve().parents[2] / "contract" / "grading-contract.json"

_raw = json.loads(CONTRACT_PATH.read_text(encoding="utf-8"))

CONTRACT_VERSION: int = _raw["version"]

DimensionKey = Enum(  # type: ignore[misc]
    "DimensionKey", {d["key"].upper(): d["key"] for d in _raw["dimensions"]}, type=str
)

DIMENSION_DESCRIPTIONS: dict = {DimensionKey(d["key"]): d["description"] for d in _raw["dimensions"]}

IMPROVEMENT_KINDS: tuple[str, ...] = tuple(_raw["improvementKinds"])

# code -> {"httpStatus": int, "retryable": bool}
ERROR_CODES: dict[str, dict] = _raw["errorCodes"]

# How the overall score is computed from dimension scores; Java implements the same rule and both
# test suites check themselves against WEIGHTING["vectors"].
WEIGHTING: dict = _raw["weighting"]
