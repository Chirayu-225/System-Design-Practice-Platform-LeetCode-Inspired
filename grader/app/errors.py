"""Typed failures. Every error leaving this service carries a contract code that says whether a retry can help."""

import time

from .contract import ERROR_CODES


class GradingError(Exception):
    def __init__(self, code: str, message: str, retry_after_s: float | None = None):
        if code not in ERROR_CODES:
            raise ValueError(f"unknown error code {code!r}")  # programming error: add it to the contract
        super().__init__(f"{code}: {message}")
        self.code = code
        self.message = message
        self.status: int = ERROR_CODES[code]["httpStatus"]
        self.retryable: bool = ERROR_CODES[code]["retryable"]
        self.retry_after_s = retry_after_s

    def body(self) -> dict:
        return {
            "code": self.code,
            "message": self.message,
            "retryable": self.retryable,
            "retry_after_s": self.retry_after_s,
        }


class Deadline:
    """
    The caller's time budget, converted to a local monotonic deadline.
    Relative (X-Timeout-Ms) rather than an absolute timestamp, so clock skew between processes can't break it.
    """

    def __init__(self, seconds: float):
        self._end = time.monotonic() + seconds

    def remaining(self) -> float:
        return self._end - time.monotonic()

    def budget(self, cap: float, floor: float = 2.0) -> float:
        """Timeout for the next call: never more than the cap, never past the deadline."""
        left = self.remaining()
        if left < floor:
            raise GradingError("DEADLINE_EXCEEDED", f"only {left:.1f}s of the caller's budget left")
        return min(cap, left)
