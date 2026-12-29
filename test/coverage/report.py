import argparse
import json
import os
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

FLOOR = 98
OUT = Path("build/coverage")


def is_source(path):
    if path.parts[0] in {"test", "lab", ".repo", "mise-tasks"}:
        return False
    if path.parts[0] == "android" and path.parts[2:4] == ("src", "test"):
        return False
    if str(path).startswith(("nightglass/test/", "extension/test/")):
        return False
    if str(path) in {"desktop/bridge_test.blood", "nightglass/test.sh"}:
        return False
    if (
        path.name == ".gitignore"
        or path.name.endswith(".d.ts")
        or str(path) == "desktop/package.blood"
    ):
        return False
    if path.suffix in {
        ".css",
        ".html",
        ".jar",
        ".json",
        ".lock",
        ".md",
        ".png",
        ".properties",
        ".svg",
        ".toml",
        ".xml",
        ".yaml",
        ".yml",
    }:
        return False
    return str(path) not in {
        ".agents/skills/brain",
        ".agents/skills/release",
        ".betterleaksignore",
        "LICENSE",
    }


def inventory():
    files = subprocess.check_output(["git", "ls-files", "-z"]).decode().split("\0")
    return {Path(f) for f in files if f and is_source(Path(f))}


def traced(report, root):
    for cls in ET.parse(report).iter("class"):
        path = (root / cls.attrib["filename"]).resolve().relative_to(Path.cwd())
        lines = cls.findall("lines/line")
        hits = [int(line.attrib["hits"]) for line in lines]
        numbers = {int(line.attrib["number"]) for line in lines}
        if not hits or min(hits) < 0 or min(numbers) < 1 or len(numbers) != len(hits):
            raise ValueError(f"Invalid line coverage in {report} for {path}")
        yield path, sum(hit > 0 for hit in hits), len(hits)


def measurements(sources):
    yield from traced(OUT / "blood/bridge/cobertura.xml", Path("desktop"))
    for name in (
        "build.sh",
        "android/gradlew",
        "nightglass/build.sh",
        "nightglass/bubo-nightglass",
    ):
        yield from traced(OUT / "scripts/shell" / name / "cobertura.xml", Path.cwd())

    for row in (OUT / "scripts/gradle.txt").read_text().splitlines():
        hits, total, name = row.split(" ", 2)
        yield Path(name).relative_to(Path.cwd()), int(hits), int(total)

    android = {
        str(p).split("/src/main/java/")[1]: p
        for p in sources
        if "/src/main/java/" in str(p)
    }
    for package in ET.parse(OUT / "android.xml").iter("package"):
        for file in package.findall("sourcefile"):
            key = f"{package.attrib['name']}/{file.attrib['name']}"
            if key in android:
                lines = file.findall("line")
                if lines or not file.findall("counter"):
                    yield (
                        android[key],
                        sum(int(line.attrib["ci"]) > 0 for line in lines),
                        len(lines),
                    )

    for name, file in json.loads((OUT / "python.json").read_text())["files"].items():
        stats = file["summary"]
        yield Path("nightglass") / name, stats["covered_lines"], stats["num_statements"]

    for row in (OUT / "native.jsonl").read_text().splitlines():
        for file in json.loads(row)["files"]:
            lines = file["lines"]
            yield (
                Path(file["file"]),
                sum(line["count"] > 0 for line in lines),
                len(lines),
            )

    for data in json.loads((OUT / "plugin.json").read_text())["data"]:
        for file in data["files"]:
            lines = file["summary"]["lines"]
            yield (
                Path(file["filename"]).relative_to(Path.cwd()),
                lines["covered"],
                lines["count"],
            )

    extension = json.loads((OUT / "extension/coverage-summary.json").read_text())
    for name, file in extension.items():
        lines = file["lines"]
        if name != "total" and lines["total"]:
            yield Path(name).relative_to(Path.cwd()), lines["covered"], lines["total"]


def summarize(sources, records):
    files = {}
    for path, hit, total in records:
        if (
            path not in sources
            or path in files
            or type(hit) is not int
            or type(total) is not int
            or not 0 <= hit <= total
        ):
            raise ValueError(f"Unexpected, duplicate or invalid coverage for {path}")
        files[path] = hit, total
    missing = sorted(sources - files.keys())
    covered = sum(hit for hit, _ in files.values())
    lines = sum(total for _, total in files.values())
    passed = not missing and lines > 0 and covered * 100 >= lines * FLOOR
    label = "Measured subset" if missing else "Whole project"
    result = [f"## Line coverage (required {FLOOR}%)", ""]
    if lines:
        result.append(
            f"{label}: {covered}/{lines} lines ({covered * 100 / lines:.4f}%)."
        )
    else:
        result.append("No executable lines measured.")
    if missing:
        result.extend(["", "Whole-project coverage unavailable. Missing reports for:"])
        result.extend(f"- `{path}`" for path in missing)
    result.extend(["", "File | Covered | Lines", "--- | ---: | ---:"])
    result.extend(
        f"`{p}` | {hit} | {total}" for p, (hit, total) in sorted(files.items())
    )
    return passed, "\n".join(result)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=["check", "summary"])
    args = parser.parse_args()
    sources = inventory()
    passed, summary = summarize(sources, measurements(sources))
    print(summary)
    (OUT / "summary.md").write_text(summary + "\n")
    if os.getenv("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary_file:
            print(summary, file=summary_file)
    if args.mode == "check" and not passed:
        raise SystemExit(
            f"Coverage gate failed. Require complete reports and at least {FLOOR}% of lines."
        )
