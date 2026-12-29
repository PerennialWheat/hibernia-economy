"""Compact offline inventory of the five Hibernia checkouts. Uses committed trees."""
import argparse
from collections import Counter
from urllib.parse import unquote
from pathlib import Path
import re
import subprocess
import sys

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


def settings(text):
    """Literal block mapping paths only. Ignore lists, comments and scalar bodies."""
    stack = []
    result = {}
    block = None
    for line in text.splitlines():
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        indent = len(line) - len(line.lstrip())
        if block is not None and indent > block:
            continue
        block = None
        while stack and stack[-1][0] >= indent:
            stack.pop()
        match = re.fullmatch(r" *([\w.*-]+):(?:\s+(.*))?", line)
        if not match:
            block = indent
            continue
        key, raw = match.groups()
        value = re.split(r"(?:^|\s)#", raw or "", maxsplit=1)[0].strip()
        stack.append((indent, key))
        result[tuple(k for _, k in stack)] = value
        if value:
            block = indent
    return result


def parity(repo, base):
    for module in ("business", "treasury", "treasury-api-plugin"):
        prefix = f"{module}/src/main/resources/"
        def read(ref, file):
            return settings(git(repo, "show", f"{ref}:{prefix}{file}.yml"))

        old, new = read(base, "config"), read("HEAD", "config")
        changes = {key for key in old if old[key] != new.get(key)}
        plugin = read(base, "plugin")
        defaults = {k[1]: v for k, v in plugin.items()
                    if len(k) == 3 and k[0] == "permissions" and k[2] == "default"}
        sources = git(repo, "grep", "-h", "-E", r'DEFAULT_(TRUE|PERMISSIONS)|"[^"]+"',
                      "HEAD", "--", f"{module}/src/main/**/*.java")
        declared = set(re.findall(r'"([\w.*-]+)"', sources))
        definitions = git(repo, "grep", "-l", "-E", "DEFAULT_(TRUE|PERMISSIONS)",
                          "HEAD", "--", f"{module}/src/main/**/*.java")
        fallback = "\n".join(git(repo, "show", path) for path in definitions.splitlines())
        enabled = set()
        for body in re.findall(r"DEFAULT_(?:TRUE|PERMISSIONS)\s*=\s*Set\.of\((.*?)\);", fallback, re.S):
            enabled.update(re.findall(r'"([\w.*-]+)"', body))
        print(f"  {module}: {len(old)} config paths, {len(defaults)} permission defaults")
        for key in sorted(changes):
            action = "missing" if key not in new else "changed"
            print(f"    review {action} setting {'.'.join(key)}")
        for key, default in sorted(defaults.items()):
            if key not in declared:
                print(f"    review permission without Java literal {key}")
            elif (default == "true") != (key in enabled):
                print(f"    review permission default {key} (Paper {default})")
        for key in sorted(enabled - defaults.keys()):
            print(f"    review additional default grant {key}")


def audit_refs(document, name):
    rows = re.findall(r"^\| " + re.escape(name) + r" \| `([0-9a-f]{7,40})` \| `([0-9a-f]{7,40})` \|", document, re.M)
    if len(rows) != 1:
        raise ValueError(f"expected one divergence baseline for {name}")
    return rows[0]


def divergence_review(repo, original, reviewed, base, incoming="upstream/main"):
    """Compare committed paths, including newly merged upstream edits to old fork overrides."""
    def paths(start, end):
        output = git(repo, "diff", "--name-only", "--no-renames", "-z", start, end)
        return set(output.rstrip("\0").split("\0")) if output else set()

    for old, tip in ((original, reviewed), (original, base), (reviewed, "HEAD")):
        if git(repo, "merge-base", old, tip) != git(repo, "rev-parse", old):
            raise ValueError(f"divergence baseline {old} is not an ancestor of {tip}")
    previous = paths(original, reviewed)
    current = paths(base, "HEAD")
    changed = paths(reviewed, "HEAD")
    merged = paths(original, base)
    pending = paths(base, incoming)
    return {
        "previous overrides touched by integrated upstream": merged & previous,
        "unchanged overrides despite integrated upstream edits": (merged & previous & current) - changed,
        "fork differences touched since review": changed & current,
        "no longer different from integrated upstream": previous - current,
        "pending upstream touching fork differences": pending & current,
    }


def ci_review(repo, document):
    """The full economy checkout has origin/main. The pinned dependencies may be shallow."""
    incoming = "origin/main"
    base = git(repo, "merge-base", "HEAD", incoming)
    refs = audit_refs(document, "hibernia-economy")
    review = divergence_review(repo, *refs, base, incoming)
    for label, paths in review.items():
        print(f"{label}: {len(paths)}")
        # The full report is retained even on a very large upstream merge.
        for path in sorted(paths):
            print("  " + ascii(path))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--docs", action="store_true", help="also check simple local Markdown links in working files")
    parser.add_argument("--impact", action="store_true", help="summarize pending upstream changes in every checkout")
    parser.add_argument("--parity", action="store_true", help="compare config paths and literal permission defaults")
    parser.add_argument("--divergences", action="store_true", help="show paths to revisit since the recorded audit")
    parser.add_argument("--ci-review", action="store_true", help="compare only the economy checkout to origin/main")
    args = parser.parse_args()
    if args.ci_review:
        ci_review(ROOT, (ROOT / "NEOFORGE-DIVERGENCES.md").read_text(encoding="utf8"))
        return 0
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
                if args.parity:
                    parity(repo, base)
            elif name in ELEMENTS:
                mirror_check(repo, base)
            if args.divergences:
                document = (ROOT / "NEOFORGE-DIVERGENCES.md").read_text(encoding="utf8")
                refs = audit_refs(document, "hibernia-economy" if name == "." else name)
                print(f"  divergence review since {refs[1]} against {refs[0]}")
                for label, paths in divergence_review(repo, *refs, base).items():
                    print(f"    {label}: {len(paths)}")
                    for path in sorted(paths):
                        print(f"      {path}")
            if args.impact and pending != "0":
                sys.stdout.flush()
                subprocess.run([sys.executable, ROOT / "ops/review-upstream.py", repo,
                                "upstream/main", "--summary"], check=True)
            if args.docs and docs_check(repo):
                failed = True
        except (OSError, ValueError, subprocess.CalledProcessError) as exc:
            print(f"  {repo.name} incomplete: {getattr(exc, 'stderr', None) or exc}")
            failed = True
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
