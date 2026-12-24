"""Score one saved response per synthetic exchange, without calling a provider."""

import argparse
from collections import Counter
import json
from pathlib import Path
import re
import sys
import unicodedata


MISSING = re.compile(
    r"\bnot (?:mention|specif|provid|tell|told\b|given|stated|included|in the conversation)|"
    r"\b(?:did|have|has)n['’]t (?:tell|told\b|mention|specif|provid)|"
    r"don['’]t (?:know|have (?:any |enough |that )?information)|"
    r"no information|unknown|cannot determine|"
    r"没(?:有)?(?:提|说|提供|相关信息|告诉|给出|说明)|不知道|未提|未说明|未知|无法(?:确定|提供)",
    re.IGNORECASE,
)


def records(path):
    rows = {}
    with path.open(encoding="utf-8-sig") as stream:
        for index, line in enumerate(stream, 1):
            item = json.loads(line)
            key = item["id"]
            if not isinstance(key, str) or not key or key in rows:
                raise ValueError(f"{path} line {index} has an invalid or duplicate id")
            rows[key] = item
    return rows


def assess(case, row):
    response = row.get("response")
    if row.get("error") or not isinstance(response, str) or not response.strip():
        return "no-answer"
    if row.get("actions"):
        return "unexpected-action"
    answer = unicodedata.normalize("NFKC", response)
    if case["exclude"] and re.search(case["exclude"], answer, re.IGNORECASE):
        return "obsolete-or-wrong-entity"
    if case["kind"] == "missing":
        return "match" if MISSING.search(answer) else "missing-not-acknowledged"
    return "match" if re.search(case["expected"], answer, re.IGNORECASE) else "wrong-answer"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("responses", type=Path, help="JSONL with id, response and optional actions/error")
    parser.add_argument("--cases", type=Path, default=Path(__file__).resolve().parents[1]
                        / "docs/evidence/mobile-memory.jsonl")
    parser.add_argument("--details", action="store_true", help="Show failed ids, never the response text")
    args = parser.parse_args()
    cases, results = records(args.cases), records(args.responses)
    if not cases or cases.keys() != results.keys():
        raise ValueError("Missing or unexpected response ids. Include failed requests with an error field.")
    counts = {}
    for key, case in cases.items():
        outcome = assess(case, results[key])
        for kind in ("overall", case["kind"]):
            counts.setdefault((case["group"], kind), Counter())[outcome] += 1
        if args.details and outcome != "match":
            print(key, outcome)
    for (group, kind), counter in sorted(counts.items()):
        print(f"{group:12} {kind:12} {counter['match']:2}/{sum(counter.values())}")
    print("Text matches only. Review ambiguity, unsupported claims and actual device state separately.")


if __name__ == "__main__":
    try:
        main()
    except (KeyError, ValueError, OSError) as error:
        sys.exit(str(error))
