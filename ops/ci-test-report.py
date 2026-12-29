"""Summarize fresh Gradle results and flag Java tests with no matching JUnit execution."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET


MODULES = ("common", "test-support", "treasury", "treasury/treasury-api", "business", "business/business-api",
           "treasury-api-plugin", "treasury-rest-api", "realty/realty-backend", "realty/realty-neoforge",
           "realty/realty-web/realty-rest")


def exclusions(module):
    excluded = set()
    build = (module / "build.gradle.kts").read_text(encoding="utf8")
    build = re.sub(r"sourceSets\.main\s*\{[^}]*}", "", build)
    for block in re.findall(r"java\.exclude\((.*?)\)", build, re.S):
        excluded.update(re.findall(r'"([^"]+\.java)"', block))
    return excluded


def inventory(module):
    ran = set()
    count = skipped = failures = 0
    for report in (module / "build/test-results/test").glob("TEST-*.xml"):
        for case in ET.parse(report).iter("testcase"):
            count += 1
            if case.find("skipped") is not None:
                skipped += 1
                continue
            failures += int(case.find("failure") is not None or case.find("error") is not None)
            ran.add(case.attrib["classname"].split("$")[0])

    # Compare by fully qualified name. A skipped suite or compiled fixture alone is not evidence.
    missing = []
    excluded = exclusions(module)
    sources = module / "src/test/java"
    for path in sources.rglob("*.java"):
        relative = path.relative_to(sources).as_posix()
        if relative in excluded:
            continue
        body = path.read_text(encoding="utf8")
        if not re.search(r"@(Test|TestFactory|TestTemplate|RepeatedTest|ParameterizedTest)\b", body):
            continue
        package = re.search(r"^package ([\w.]+);", body, re.M)
        name = (package[1] + "." if package else "") + path.stem
        if name not in ran:
            missing.append(name)
    return count, skipped, failures, len(excluded), sorted(missing)


# These modules have a reviewed exclusion inventory and no abstract test-only suites.
REQUIRE_EXECUTION = {"treasury", "business", "treasury-api-plugin"}


def main():
    print("### JVM verification\n\nModule | Cases | Skipped | Failed | Explicit Paper exclusions")
    print("---|---:|---:|---:|---:")
    review = []
    empty = []
    unexecuted = []
    for module in MODULES:
        total, skipped, failed, excluded, missing = inventory(Path(module))
        print(f"{module} | {total} | {skipped} | {failed} | {excluded}")
        if total == skipped:
            empty.append(module)
        review.extend(missing)
        if module in REQUIRE_EXECUTION:
            unexecuted.extend(missing)
    if review:
        print("\nCheck Java sources without matching executed classes (includes abstract fixtures):\n")
        for name in review:
            print("    " + name)
    if empty:
        raise SystemExit("No executed JVM tests in " + ", ".join(empty))
    if unexecuted:
        raise SystemExit("No executed cases for " + ", ".join(unexecuted))


if __name__ == "__main__":
    main()
