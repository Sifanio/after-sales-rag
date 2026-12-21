"""Evaluate evidence retrieval and review behavior against local fixtures."""

import argparse
import json
from pathlib import Path
from urllib.request import Request, urlopen


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    default_cases = Path(__file__).resolve().parents[1] / "evaluation" / "cases.json"
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--cases", type=Path, default=default_cases)
    args = parser.parse_args()
    cases = json.loads(args.cases.read_text(encoding="utf-8"))
    hits = evidence_cases = reviews = review_cases = 0
    for case in cases:
        payload = {field: case[field] for field in ("site", "orderDate", "question")}
        request = Request(args.base_url.rstrip("/") + "/api/ask", data=json.dumps(payload).encode(),
                          headers={"Content-Type": "application/json"})
        with urlopen(request, timeout=40) as response:
            result = json.load(response)
            mode = response.headers.get("X-Policy-Retrieval", "?")
        ids = [item["id"] for item in result.get("citations", [])]
        if case.get("expectedReview"):
            passed = result["status"] == "REVIEW"
            reviews += passed
            review_cases += 1
        else:
            passed = case["expectedId"] in ids
            hits += passed
            evidence_cases += 1
        print(f'{"PASS" if passed else "FAIL"} {case["name"]} [{mode}] {result["status"]} {", ".join(ids)}')
    print(f"Expected evidence: {hits}/{evidence_cases}; expected review: {reviews}/{review_cases}")
    return 0 if (hits, reviews) == (evidence_cases, review_cases) else 1


if __name__ == "__main__":
    raise SystemExit(main())
