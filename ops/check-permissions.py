"""Check Paper defaults and annotated command bindings against the port. No server required."""
import argparse
from collections import Counter
from pathlib import Path
import re
import runpy

ROOT = Path(__file__).resolve().parents[1]
tools = runpy.run_path(str(ROOT / "ops/port-check.py"))
git = tools["git"]
settings = tools["settings"]


def defaults(descriptor):
    return {k[1]: v for k, v in settings(descriptor).items()
            if len(k) == 3 and k[0] == "permissions" and k[2] == "default"}


def grants(source, names):
    bodies = re.findall(r"\b(?:" + names + r")\s*=\s*Set\.of\((.*?)\);", source, re.S)
    return set(re.findall(r'"([\w.*-]+)"', "\n".join(bodies)))


def compare(expected, public, restricted):
    for node in sorted(expected.keys() | public | restricted):
        actual = "true" if node in public else "false" if node in restricted else "op"
        if node in public & restricted or expected.get(node) != actual:
            yield f"{node}: Paper {expected.get(node)}, port {actual}"


def bindings(source):
    """Match literal permissions to the route or class in the same annotation block."""
    result = Counter()
    for block in re.findall(r"(?m)(?:^[ \t]*@\w+[^\n]*\n)+", source + "\n"):
        permissions = tuple(sorted(re.findall(r'@Permission\("([^"]+)"\)', block)))
        for kind, args in re.findall(r'@(Command|Route)\(([^\n)]*)\)', block):
            for literal in re.findall(r'"([^"]*)"', args):
                result[kind, literal, permissions] += 1
    return result


def check(base):
    issues = []
    for module in ("treasury", "business", "treasury-api-plugin", "realty"):
        realty = module == "realty"
        folder = ROOT / ("realty/realty-neoforge" if realty else module) / "src/main"
        if realty:
            descriptor = (ROOT / "realty/realty-paper/src/main/resources/paper-plugin.yml").read_text(encoding="utf8")
        else:
            descriptor = git(ROOT, "show", f"{base}:{module}/src/main/resources/plugin.yml")
        expected = defaults(descriptor)
        if module == "treasury":
            # /find moved to Treasury along with the Elements bridge.
            expected["ChestShop.find"] = defaults(git(ROOT, "show",
                f"{base}:chestshop/src/main/resources/plugin.yml"))["ChestShop.find"]
        files = {p.relative_to(ROOT).as_posix(): p.read_text(encoding="utf8")
                 for p in (folder / "java").rglob("*.java")}
        source = "\n".join(files.values())
        public = grants(source, "DEFAULT_TRUE|DEFAULT_PERMISSIONS")
        restricted = grants(source, "EXPLICIT_ONLY")
        if module == "treasury-api-plugin":
            if '!"treasuryapi.government.issue".equals(permission)' in source:
                restricted.add("treasuryapi.government.issue")
            if "DeveloperAppSessions.PERMISSION.equals(permission)" in source and "appsVisible.test(" in source:
                restricted.add("treasuryapi.apps")
        if not expected or not public:
            raise ValueError(f"{module}: missing permission definitions")
        issues.extend(compare(expected, public, restricted))
        print(f"{module}: {len(expected)} defaults ({len(public)} public, {len(restricted)} explicit/dynamic)")
        if realty:
            continue
        paths = git(ROOT, "grep", "-l", "-E", r"^\s*@(Command|Route)\(", base,
                    "--", f"{module}/src/main/**/*.java")
        count = 0
        for ref in paths.splitlines():
            path = ref.split(":", 1)[1]
            old = bindings(git(ROOT, "show", ref))
            count += sum(old.values())
            for key in (old - bindings(files.get(path, ""))).elements():
                issues.append(f"{path}: missing {key}")
        print(f"  {count} upstream annotated aliases/routes checked")
    return issues


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True)
    errors = check(parser.parse_args().base)
    for error in errors:
        print("REVIEW", error)
    raise SystemExit(int(bool(errors)))
