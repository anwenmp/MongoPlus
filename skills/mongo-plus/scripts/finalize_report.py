"""Summarize actual local runs. No fabricated test results or rewritten skill content."""
import json
from pathlib import Path

folder = Path(__file__).resolve().parents[1] / "validation"


def latest(name):
    pointer = folder / ("latest-" + name + ".txt")
    if not pointer.is_file():
        return {}
    where = Path(pointer.read_text(encoding="utf8").strip())
    return json.loads((where / "results.json").read_text(encoding="utf8"))


build = latest("build")
checks = latest("checks")
live = latest("live")
summary = {
    "modules": {row["module"]: row["status"] for row in build.get("results", [])},
    "validation": checks.get("status", "NOT_RUN"),
    "snippets": checks.get("checks", {}).get("javaSnippets", {}).get("passed", 0),
    "live": live.get("status", "NOT_RUN"),
    "cases": live.get("cases", []),
}
print(json.dumps(summary, ensure_ascii=False, indent=2))
if checks.get("errors") or any(value != "PASS" for value in summary["modules"].values()):
    raise SystemExit(1)
