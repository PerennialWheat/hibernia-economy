"""Compact offline inventory of the five Hibernia checkouts. Uses committed trees."""
import argparse
from collections import Counter
from urllib.parse import unquote
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
ELEMENTS = ("Elements-Economy", "Elements-Vault")
MODULES = ("realty", "hibernia-framework")


def git(repo, *args):
    return subprocess.check_output(["git", "-C", repo, *args], encoding="utf8",
                                   stderr=subprocess.PIPE).rstrip()


def contracts(lines):
    """Compare literal root aliases, routes and permission declarations per Java file."""
    result = Counter()
    for line in lines:
        match = re.fullmatch(
            r"[^:]+:(.*?):\s*@(Command|Route|Permission)\((.*)\).*", line
        )
        if not match:
            raise ValueError(f"cannot parse annotation: {line}")
        path, annotation, args = match.groups()
        for literal in re.findall(r'"([^"]*)"', args):
            result[path, annotation, literal] += 1
    return result


def command_check(repo, base):
    def scan(ref):
        return contracts(git(repo, "grep", "-E", r"^\s*@(Command|Route|Permission)\(",
                             ref, "--", "treasury/src/main/**/*.java",
                             "business/src/main/**/*.java", "treasury-api-plugin/src/main/**/*.java").splitlines())
    old, new = scan(base), scan("HEAD")
    print(f"  command literals: {sum(old.values())} baseline, {sum((old - new).values())} removed, {sum((new - old).values())} added")
    for path, kind, value in sorted(old - new):
        print(f"    review {Path(path).name} @{kind}({value!r})")


def mirror_check(repo, base):
    changed = set(git(repo, "diff", "--no-renames", "--name-only", base, "HEAD",
                      "--", "src/main/java", "versions/common/src/main/java").splitlines())
    prefix = "versions/common/"
    files = set(git(repo, "ls-tree", "-r", "--name-only", "HEAD", "--", "src/main/java", "versions/common/src/main/java").splitlines())
    for name in sorted(changed):
        other = name[len(prefix):] if name.startswith(prefix) else prefix + name
        if other not in changed and other in files:
            print(f"  review one-sided edit: {name}")


def pins(root):
    refs = {}
    for line in git(root, "ls-tree", "HEAD", *MODULES).splitlines():
        mode, kind, sha, name = line.split()
        if kind == "commit":
            refs[name] = sha
    workflow = git(root, "show", "HEAD:.github/workflows/neoforge.yml")
    refs.update(re.findall(r"repository: PerennialWheat/(Elements-[\w-]+)\s+ref: ([a-f0-9]{40})\b", workflow))
    return refs


def docs_check(repo):
    # Check local working files so authors can validate links before committing.
    files = git(repo, "ls-files", "--cached", "--others", "--exclude-standard",
                "--", "*.md").splitlines()
    missing = 0
    for name in files:
        page = repo / name
        if not page.is_file():
            continue
        fence = None
        for number, line in enumerate(page.read_text(encoding="utf8").splitlines(), 1):
            marker = line.lstrip()[:3]
            if marker in ("```", "~~~"):
                fence = None if marker == fence else fence or marker
                continue
            if fence:
                continue
            for target in re.findall(r"\]\(([^\s)]+)", line):
                path = unquote(re.split(r"[?#]", target.strip("<>"), maxsplit=1)[0])
                if not path or path.startswith("/") or ":" in path:
                    continue
                if not (page.parent / path).exists():
                    print(f"  {name}:{number} missing {path}")
                    missing += 1
    print(f"  Markdown: {len(files)} paths, {missing} missing relative targets")
    return missing


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--docs", action="store_true", help="also check simple local Markdown links in working files")
    args = parser.parse_args()
    expected = pins(ROOT)
    failed = False
    print("Committed trees | cached refs only | dirty count includes untracked entries")
    for name in (".", *MODULES, *ELEMENTS):
        repo = (ROOT.parent if name in ELEMENTS else ROOT) / name
        try:
            if Path(git(repo, "rev-parse", "--show-toplevel")).resolve() != repo.resolve():
                raise ValueError("checkout missing")
            head = git(repo, "rev-parse", "HEAD")
            branch = git(repo, "branch", "--show-current") or "detached"
            dirty = len(git(repo, "status", "--porcelain").splitlines())
            pin = ""
            if name != ".":
                pin = "pin OK" if expected.get(name) == head else "expected " + expected.get(name, "missing pin")[:10]
            print(f"{repo.name} {branch} {head[:10]} dirty={dirty} {pin}".rstrip())
            base = git(repo, "merge-base", "HEAD", "upstream/main")
            pending = git(repo, "rev-list", "--count", "HEAD..upstream/main")
            print(f"  upstream {base[:10]} +{pending} pending")
            if git(repo, "branch", "-r", "--list", "origin/main"):
                behind = git(repo, "rev-list", "--count", "origin/main..upstream/main")
                if behind != "0":
                    print(f"  origin/main lacks {behind} upstream commits")
            if name == ".":
                command_check(repo, base)
            elif name in ELEMENTS:
                mirror_check(repo, base)
            if args.docs and docs_check(repo):
                failed = True
        except (OSError, ValueError, subprocess.CalledProcessError) as exc:
            print(f"  {repo.name} incomplete: {getattr(exc, 'stderr', None) or exc}")
            failed = True
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
