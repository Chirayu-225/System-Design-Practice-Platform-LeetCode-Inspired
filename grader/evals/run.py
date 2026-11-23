"""
Eval harness: does the grader give the scores it should, and does it give them consistently?

Runs every golden answer in cases.json through the real LLM grader, once per provider (no failover,
so every score is attributed to one model), N times each, and reports per provider:
  - band accuracy: is the mean score inside the expected band?
  - spread:        standard deviation across repeats of the same answer (lower = more consistent)
  - ordering:      for each problem, does weak < medium < strong hold?
  - tier bias:     mean distance from the band's centre for weak / medium / strong answers
                   (e.g. "medium -2.6" means medium answers score 2.6 below the middle of their band)
For every case outside its band it prints the per-dimension scores and the grader's comments,
which is what you need to decide: is the prompt miscalibrated, or is the band wrong?

Usage (from the grader folder, with real keys in .env):
    .venv\\Scripts\\python -m evals.run                          # every provider with a key, 3 repeats
    .venv\\Scripts\\python -m evals.run --providers groq --repeats 2
    .venv\\Scripts\\python -m evals.run --case flash-medium --repeats 5
    .venv\\Scripts\\python -m evals.run --failover               # the normal gemini->groq router, as in production
    .venv\\Scripts\\python -m evals.run --providers groq --tier medium --repeats 1   # cheapest useful re-check

Quota protection: a provider's suite stops after 3 consecutive provider errors (--max-consecutive-errors), and a
rate limit that names a Retry-After is waited out (up to --max-wait seconds) instead of being called again.
Errors are saved with the provider's real message, so a failed run still tells you why.

Each case costs one LLM call per repeat per provider (two if the JSON needs repair). The full suite at
3 repeats with 2 providers is about 72 calls, so on free tiers use --case or --providers while iterating.
Results are saved to evals/results/ so you can compare prompt versions over time.
"""

import argparse
import asyncio
import dataclasses
import json
import os
import re
import statistics
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
MIGRATIONS = HERE.parents[1] / "app" / "src" / "main" / "resources" / "db" / "migration"
SEED_SQL = MIGRATIONS / "V2__seed_problems.sql"
WEIGHTS_SQL = MIGRATIONS / "V4__dimension_weights.sql"
TIERS = ("weak", "medium", "strong")

# ('slug', 'title', 'CATEGORY', 'LEVEL', $p$prompt$p$, $r$rubric$r$::jsonb)
_WEIGHTS = re.compile(r"jsonb_set\(rubric, '\{weights\}', '(\{[^']*\})'::jsonb\) WHERE slug = '([^']+)'")
_ROW = re.compile(r"\('([^']+)',\s*'((?:[^']|'')+)',\s*'([A-Z_]+)',\s*'([A-Z]+)',\s*\$p\$(.*?)\$p\$,\s*\$r\$(.*?)\$r\$::jsonb\)", re.S)


def load_problems() -> dict:
    """Reads problems straight from the migrations (V2 rubrics + V4 weights), so evals use what the app uses."""
    problems = {}
    for slug, title, category, level, prompt, rubric in _ROW.findall(SEED_SQL.read_text(encoding="utf-8")):
        r = json.loads(rubric)
        problems[slug] = {
            "problem_title": title.replace("''", "'"), "problem_prompt": prompt, "category": category, "level": level,
            "rubric": {"must_have": r["mustHave"], "tradeoffs": r["tradeoffs"], "red_flags": r["redFlags"],
                       "expectations": r["expectations"]},
        }
    for weights, slug in _WEIGHTS.findall(WEIGHTS_SQL.read_text(encoding="utf-8")):
        if slug not in problems:
            raise SystemExit(f"V4 sets weights for unknown problem {slug!r}")
        problems[slug]["rubric"]["weights"] = json.loads(weights)
    unweighted = [slug for slug, p in problems.items() if "weights" not in p["rubric"]]
    if unweighted:
        print(f"WARNING: no weights for {unweighted}; their overall score is an equal-weight mean")
    return problems


def tier_of(case_id: str) -> str:
    return case_id.rsplit("-", 1)[1]


def summarize(label: str, rows: list[dict]) -> dict:
    """Band accuracy, consistency, ordering and per-tier bias for one provider's rows."""
    scored = [r for r in rows if r["mean"] is not None]

    order_ok, order_total, order_failures = 0, 0, []
    by_problem: dict = {}
    for r in scored:
        by_problem.setdefault(r["problem"], {})[tier_of(r["id"])] = r["mean"]
    for slug, t in by_problem.items():
        if all(k in t for k in TIERS):
            order_total += 1
            if t["weak"] < t["medium"] < t["strong"]:
                order_ok += 1
            else:
                order_failures.append(f"{slug}: weak {t['weak']} / medium {t['medium']} / strong {t['strong']}")

    bias = {}
    for tier in TIERS:
        offsets = [r["mean"] - sum(r["band"]) / 2 for r in scored if tier_of(r["id"]) == tier]
        if offsets:
            bias[tier] = round(statistics.mean(offsets), 2)

    return {
        "provider": label,
        "cases": len(rows),
        "band_accuracy": round(sum(r["in_band"] for r in rows) / len(rows), 2) if rows else 0,
        "mean_stdev": round(statistics.mean(r["stdev"] for r in scored), 2) if scored else None,
        "ordering": f"{order_ok}/{order_total}",
        "order_failures": order_failures,
        "tier_bias": bias,
        "errors": sum(len(r["errors"]) for r in rows),
        "stopped_early": any(r.get("suite_stopped_early") for r in rows),
        "error_samples": [e["message"] for r in rows for e in r["errors"]][:3],
    }


def explain_miss(row: dict) -> None:
    """Why did this case land outside its band? Mean score per dimension, plus the grader's own words."""
    runs = row["runs"]
    if not runs:
        return
    keys = [d["key"] for d in runs[0]["dimensions"]]
    for key in keys:
        scores = [next(d["score"] for d in run["dimensions"] if d["key"] == key) for run in runs]
        comment = next(d["comment"] for d in runs[0]["dimensions"] if d["key"] == key)
        print(f"        {key:<22} {statistics.mean(scores):>4.1f}  {comment[:150]}")
    for gap in runs[0]["gaps"][:4]:
        print(f"        gap: {gap[:150]}")


PROVIDER_ERRORS = {"UPSTREAM_RATE_LIMITED", "UPSTREAM_UNAVAILABLE", "PROVIDER_CONFIG"}


async def run_suite(label: str, settings, cases: list[dict], problems: dict, repeats: int, sleep_s: float,
                    max_consecutive_errors: int = 3, max_wait_s: float = 90.0) -> list[dict]:
    import httpx

    from app.errors import Deadline, GradingError
    from app.grader import LLMGrader
    from app.providers import build_router
    from app.schemas import GradeRequest

    print(f"\n=== {label}: {len(cases)} cases x {repeats} repeats")
    rows = []
    consecutive = 0
    tripped = False
    async with httpx.AsyncClient() as client:
        grader = LLMGrader(settings, build_router(settings, client))
        for case in cases:
            if tripped:
                break
            req = GradeRequest.model_validate({**problems[case["problem"]], "answer": case["answer"]})
            runs, errors = [], []
            for _ in range(repeats):
                if tripped:
                    break
                try:
                    result = await grader.grade(req, Deadline(90))
                    runs.append({
                        "overall": result.overall,
                        "model": result.model,
                        "dimensions": [{"key": d.key.value, "score": d.score, "comment": d.comment}
                                       for d in result.dimensions],
                        "strengths": result.strengths,
                        "gaps": result.gaps,
                        "tokens": [result.usage.input_tokens, result.usage.output_tokens],
                    })
                except GradingError as e:
                    consecutive += 1
                    errors.append({"code": e.code, "message": e.message, "retry_after_s": e.retry_after_s})
                    print(f"      {label} error {consecutive}/{max_consecutive_errors}: {e.code}: {e.message[:200]}")
                    if e.code in PROVIDER_ERRORS and consecutive >= max_consecutive_errors:
                        tripped = True
                        print(f"      CIRCUIT OPEN for {label}: {consecutive} provider errors in a row; "
                              f"stopping this suite so we don't burn more quota.")
                        break
                    if e.code == "UPSTREAM_RATE_LIMITED" and e.retry_after_s:
                        wait = min(e.retry_after_s, max_wait_s)
                        print(f"      waiting {wait:.0f}s (Retry-After {e.retry_after_s:.0f}s)")
                        time.sleep(wait)
                else:
                    consecutive = 0
                time.sleep(sleep_s)

            scores = [r["overall"] for r in runs]
            lo, hi = case["band"]
            mean = statistics.mean(scores) if scores else None
            row = {
                "id": case["id"], "problem": case["problem"], "band": case["band"], "scores": scores,
                "mean": round(mean, 2) if mean is not None else None,
                "stdev": round(statistics.pstdev(scores), 2) if len(scores) > 1 else 0.0,
                "in_band": mean is not None and lo <= mean <= hi,
                "errors": errors, "runs": runs,
            }
            rows.append(row)
            mark = "PASS" if row["in_band"] else ("ERR " if mean is None else "MISS")
            print(f"{mark}  {case['id']:<16} band {lo:>4}-{hi:<4} mean {row['mean']!s:>5}  "
                  f"stdev {row['stdev']:<4} scores {scores} {('errors ' + str([x['code'] for x in errors])) if errors else ''}")
            if mark == "MISS":
                explain_miss(row)
    if tripped:
        done = {r["id"] for r in rows}
        skipped = [c["id"] for c in cases if c["id"] not in done]
        print(f"      not run (circuit open): {skipped}")
        for r in rows:
            r["suite_stopped_early"] = True
    return rows


async def main() -> int:
    # Model comments can contain characters (e.g. U+2011) that a redirected Windows stdout (cp1252) can't encode.
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--repeats", type=int, default=3, help="runs per case; 3+ is needed to measure consistency")
    ap.add_argument("--case", help="run only this case id")
    ap.add_argument("--tier", choices=TIERS, help="run only weak, medium or strong answers")
    ap.add_argument("--max-consecutive-errors", type=int, default=3,
                    help="stop a provider's suite after this many provider errors in a row")
    ap.add_argument("--max-wait", type=float, default=90.0, help="longest Retry-After (seconds) to wait out")
    ap.add_argument("--providers", help="comma-separated, each run separately (default: every provider with a key)")
    ap.add_argument("--failover", action="store_true", help="one suite through the normal failover router instead")
    ap.add_argument("--sleep", type=float, default=float(os.getenv("EVAL_SLEEP_S", "15")),
                    help="seconds between calls, to stay under free-tier rate limits")
    args = ap.parse_args()

    os.environ["GRADER_MODE"] = "llm"
    from app.config import get_settings
    from app.prompts import PROMPT_VERSION

    settings = get_settings()
    problems = load_problems()
    cases = json.loads((HERE / "cases.json").read_text(encoding="utf-8"))["cases"]
    if args.tier:
        cases = [c for c in cases if tier_of(c["id"]) == args.tier]
    if args.case:
        cases = [c for c in cases if c["id"] == args.case]
        if not cases:
            print(f"no case {args.case!r}")
            return 2

    if args.failover:
        suites = [("failover:" + "+".join(settings.providers), settings)]
    else:
        wanted = [p.strip() for p in args.providers.split(",")] if args.providers else list(settings.providers)
        missing = [p for p in wanted if p not in settings.providers]
        if missing:
            print(f"no API key configured for {missing}; available: {list(settings.providers)}")
            return 2
        # One provider per suite, no failover: a score is only meaningful if you know which model gave it.
        suites = [(p, dataclasses.replace(settings, providers=(p,))) for p in wanted]

    results = {}
    for label, suite_settings in suites:
        results[label] = await run_suite(label, suite_settings, cases, problems, args.repeats, args.sleep,
                                       args.max_consecutive_errors, args.max_wait)

    summaries = [summarize(label, rows) for label, rows in results.items()]
    print(f"\nSUMMARY  prompt {PROMPT_VERSION}, {args.repeats} repeats")
    for s in summaries:
        print(f"  {s['provider']:<22} band_accuracy {s['band_accuracy']:<5} mean_stdev {s['mean_stdev']!s:<5} "
              f"ordering {s['ordering']:<5} tier_bias {s['tier_bias']} errors {s['errors']}"
              f"{' STOPPED EARLY' if s['stopped_early'] else ''}")
        for m in s["error_samples"]:
            print(f"    error sample: {m[:200]}")
        for f in s["order_failures"]:
            print(f"    ORDER {f}")

    out = HERE / "results"
    out.mkdir(exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    path = out / f"{stamp}-{PROMPT_VERSION}-{'+'.join(results)}.json".replace(":", "_")
    from app.contract import CONTRACT_VERSION
    path.write_text(json.dumps({"prompt_version": PROMPT_VERSION, "contract_version": CONTRACT_VERSION,
                                "repeats": args.repeats,
                                "summaries": summaries, "results": results}, indent=1), encoding="utf-8")
    print(f"saved {path.relative_to(HERE.parent)}")

    ok = all(s["band_accuracy"] >= 0.75 and not s["order_failures"] and s["errors"] == 0 for s in summaries)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
