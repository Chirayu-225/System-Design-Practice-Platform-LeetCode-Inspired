"""
Eval harness: does the grader give the scores it should, and does it give them consistently?

Runs every golden answer in cases.json through the real LLM grader N times and reports:
  - band accuracy: is the mean score inside the expected band?
  - spread: standard deviation across repeated runs of the same answer (lower = more consistent)
  - ordering: for each problem, does weak < medium < strong hold?

Usage (from the grader folder, with real keys in .env):
    .venv\\Scripts\\python -m evals.run                     # all cases, 2 repeats
    .venv\\Scripts\\python -m evals.run --repeats 3
    .venv\\Scripts\\python -m evals.run --provider groq     # compare providers
    .venv\\Scripts\\python -m evals.run --case url-strong

Each case costs one LLM call per repeat (two if the JSON needs repair), so keep runs small on free tiers.
Results are saved to evals/results/ so you can compare prompt versions over time.
"""

import argparse
import asyncio
import json
import os
import re
import statistics
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
SEED_SQL = HERE.parents[1] / "app" / "src" / "main" / "resources" / "db" / "migration" / "V2__seed_problems.sql"

# ('slug', 'title', 'CATEGORY', 'LEVEL', $p$prompt$p$, $r$rubric$r$::jsonb)
_ROW = re.compile(r"\('([^']+)',\s*'((?:[^']|'')+)',\s*'([A-Z_]+)',\s*'([A-Z]+)',\s*\$p\$(.*?)\$p\$,\s*\$r\$(.*?)\$r\$::jsonb\)", re.S)


def load_problems() -> dict:
    """Reads problems straight from the seed migration, so the evals always use the real rubrics."""
    problems = {}
    for slug, title, category, level, prompt, rubric in _ROW.findall(SEED_SQL.read_text(encoding="utf-8")):
        r = json.loads(rubric)
        problems[slug] = {
            "problem_title": title.replace("''", "'"), "problem_prompt": prompt, "category": category, "level": level,
            "rubric": {"must_have": r["mustHave"], "tradeoffs": r["tradeoffs"], "red_flags": r["redFlags"],
                       "expectations": r["expectations"]},
        }
    return problems


async def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--repeats", type=int, default=2)
    ap.add_argument("--case", help="run only this case id")
    ap.add_argument("--provider", choices=["gemini", "groq"], help="use only this provider (default: LLM_PROVIDERS)")
    ap.add_argument("--sleep", type=float, default=float(os.getenv("EVAL_SLEEP_S", "4")),
                    help="seconds between calls, to stay under free-tier rate limits")
    args = ap.parse_args()

    if args.provider:
        os.environ["LLM_PROVIDERS"] = args.provider
    os.environ["GRADER_MODE"] = "llm"

    import httpx

    from app.config import get_settings
    from app.errors import Deadline, GradingError
    from app.grader import LLMGrader
    from app.prompts import PROMPT_VERSION
    from app.providers import build_router
    from app.schemas import GradeRequest

    settings = get_settings()
    problems = load_problems()
    cases = json.loads((HERE / "cases.json").read_text(encoding="utf-8"))["cases"]
    if args.case:
        cases = [c for c in cases if c["id"] == args.case]
        if not cases:
            print(f"no case {args.case!r}")
            return 2

    rows = []
    async with httpx.AsyncClient() as client:
        grader = LLMGrader(settings, build_router(settings, client))
        for case in cases:
            req = GradeRequest.model_validate({**problems[case["problem"]], "answer": case["answer"]})
            scores, models, errors = [], set(), []
            for _ in range(args.repeats):
                try:
                    result = await grader.grade(req, Deadline(90))
                    scores.append(result.overall)
                    models.add(result.model)
                except GradingError as e:
                    errors.append(e.code)
                time.sleep(args.sleep)
            lo, hi = case["band"]
            mean = statistics.mean(scores) if scores else None
            row = {
                "id": case["id"], "problem": case["problem"], "band": case["band"], "scores": scores,
                "mean": round(mean, 2) if mean is not None else None,
                "stdev": round(statistics.pstdev(scores), 2) if len(scores) > 1 else 0.0,
                "in_band": mean is not None and lo <= mean <= hi,
                "models": sorted(models), "errors": errors,
            }
            rows.append(row)
            mark = "PASS" if row["in_band"] else "FAIL"
            print(f"{mark}  {case['id']:<16} band {lo:>4}-{hi:<4} mean {row['mean']!s:>5}  "
                  f"stdev {row['stdev']:<4} scores {scores} {('errors ' + str(errors)) if errors else ''}")

    # weak < medium < strong, per problem
    order_ok, order_total = 0, 0
    by_problem: dict = {}
    for r in rows:
        by_problem.setdefault(r["problem"], {})[r["id"].rsplit("-", 1)[1]] = r["mean"]
    for slug, tiers in by_problem.items():
        if all(tiers.get(t) is not None for t in ("weak", "medium", "strong")):
            order_total += 1
            if tiers["weak"] < tiers["medium"] < tiers["strong"]:
                order_ok += 1
            else:
                print(f"ORDER {slug}: weak {tiers['weak']} / medium {tiers['medium']} / strong {tiers['strong']}")

    scored = [r for r in rows if r["mean"] is not None]
    summary = {
        "prompt_version": PROMPT_VERSION,
        "providers": list(settings.providers),
        "repeats": args.repeats,
        "band_accuracy": round(sum(r["in_band"] for r in rows) / len(rows), 2) if rows else 0,
        "mean_stdev": round(statistics.mean(r["stdev"] for r in scored), 2) if scored else None,
        "ordering": f"{order_ok}/{order_total}",
        "errors": sum(len(r["errors"]) for r in rows),
    }
    print("\nSUMMARY", json.dumps(summary))

    out = HERE / "results"
    out.mkdir(exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    path = out / f"{stamp}-{PROMPT_VERSION}-{'+'.join(settings.providers)}.json"
    path.write_text(json.dumps({"summary": summary, "cases": rows}, indent=1), encoding="utf-8")
    print(f"saved {path.relative_to(HERE.parent)}")
    return 0 if summary["band_accuracy"] >= 0.75 and order_ok == order_total else 1


if __name__ == "__main__":
    sys.exit(asyncio.run(main()))
