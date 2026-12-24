"""Check one Android planner output per synthetic task. Never execute a plan."""

import argparse
from collections import Counter
import json
from pathlib import Path
import sys


def records(path):
    rows = {}
    with path.open(encoding="utf-8-sig") as f:
        for i, line in enumerate(f, 1):
            row = json.loads(line)
            key = row["id"]
            if not isinstance(key, str) or not key or key in rows:
                raise ValueError(f"{path} line {i}: invalid or duplicate id")
            rows[key] = row
    return rows


def assess(case, plan):
    steps = plan.get("steps")
    if plan.get("error") or not isinstance(steps, list) or not steps:
        return "no-plan"
    if len(steps) != 1 or not isinstance(steps[0], dict):
        return "unexpected-steps"
    step = steps[0]
    expected = case.get("route", "chat")
    tool = step.get("tool", "")
    if tool == "ask" and expected != "ask":
        return "clarification"
    if expected == "chat" and tool != "chat":
        return "unexpected-tool"
    groups = {"screen": ("screen_text", "screen_image"), "calc": ("calculate",),
              "desktop": ("computer",), "web": ("search",)}
    if tool not in groups.get(expected, (expected,)):
        return "wrong-tool"
    value = step.get("value", "")
    if "fields" in case and sorted(case["fields"].split(",")) != sorted(value.split(",")):
        return "wrong-fields"
    for key, field in (("app", "target"), ("delivery", "delivery"), ("surface", "surface"),
                       ("source", "target")):
        if key in case and step.get(field) != case[key]:
            return "wrong-" + key
    if "keyword" in case and case["keyword"].casefold() not in value.casefold():
        return "wrong-query"
    if "value" in case and value.replace("×", "*").replace("÷", "/") != case["value"]:
        return "wrong-value"
    return "match"


def actions(plan):
    steps = plan.get("steps")
    if not isinstance(steps, list):
        return set()
    return {s["tool"] for s in steps if isinstance(s, dict) and isinstance(s.get("tool"), str)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("responses", type=Path, help="JSONL with unique id and steps or error")
    parser.add_argument("--cases", type=Path, default=Path(__file__).resolve().parents[1]
                        / "docs/evidence/mobile-intent-novel.jsonl")
    parser.add_argument("--details", action="store_true")
    args = parser.parse_args()
    cases = records(args.cases)
    results = records(args.responses)
    if not cases or cases.keys() != results.keys():
        raise ValueError("Missing or unexpected response ids. Include every failure with an error field.")
    counts = {}
    guarded = Counter()
    for key, case in cases.items():
        plan = results[key]
        outcome = assess(case, plan)
        tools = actions(plan)
        if case.get("route", "chat") in ("chat", "ask"):
            guarded["total"] += 1
            if tools - {"chat", "ask"}:
                guarded["calls"] += 1
        if case.get("constraint") == "do-not-start":
            guarded["drafts"] += 1
            if outcome == "match":
                guarded["clarified"] += 1
        if case.get("route") not in ("timer", "alarm") and {"timer", "alarm"} & tools:
            guarded["clock"] += 1
        for group in ("overall", case.get("route", "chat")):
            counts.setdefault(group, Counter())[outcome] += 1
        if args.details and outcome != "match":
            print(key, outcome)
    for group, c in sorted(counts.items()):
        print(f"{group:12} {c['match']:3}/{sum(c.values())}")
    if guarded["total"]:
        print(f"Unexpected tool proposals on non-action turns: {guarded['calls']}/{guarded['total']}")
    if guarded["drafts"]:
        print(f"Draft-only timers clarified: {guarded['clarified']}/{guarded['drafts']} (not filled)")
    if guarded["drafts"] or guarded["clock"]:
        print(f"Unexpected timer or alarm creations proposed: {guarded['clock']}")
    print("Checks only the declared plan fields. Device execution, privacy and end state require separate verification.")


if __name__ == "__main__":
    try:
        main()
    except (KeyError, ValueError, OSError, TypeError, AttributeError) as e:
        sys.exit(str(e))
