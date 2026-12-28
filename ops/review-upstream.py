"""Report the upstream paths that need review before a NeoForge merge."""

import argparse
import re
from collections import Counter
from pathlib import Path
import subprocess


def classify(path, patched):
    if path.startswith("chestshop/"):
        return "replaced by Elements"
    if path in ("realty", "hibernia-framework"):
        return "review submodule pin separately"
    if path.startswith(("realty-paper", "realty-areashop-importer/")):
        return "inspect Paper behavior and port if needed"
    if path in patched:
        return "reconcile fork changes"
    if path.endswith((".kts", ".gradle", ".toml", ".properties", ".yml", ".yaml", ".sql")):
        return "review build, config or schema"
    if any(key in path.lower() for key in ("/command", "/listener", "/event", "/adapter", "/integration", "/permission")):
        return "check platform counterpart"
    return "verify shared source and tests"


def verification(path):
    """Keep changed checks visible even when their source merged without conflicts."""
    if path.startswith((".github/workflows/", ".github/actions/")):
        return "review CI coverage and triggers"
    if "/db/migration/" in "/" + path and path.endswith(".sql"):
        return "check migration version and upgrade"
    if (re.search(r"(^|/)(src/test[^/]*|tests?|e2e|integration)/", path)
            or re.search(r"(_test\.py|/test_[^/]+\.py|\.(spec|test)\.[^/]+)$", path)):
        return "verify test runs on NeoForge"
    return None


def signals(diff):
    """Inspect added and removed lines, including platform code in shared-looking files."""
    current = None
    flags = {}
    for line in diff.splitlines():
        if line.startswith("diff --git "):
            current = None
        elif line.startswith("--- a/") or line.startswith("+++ b/"):
            current = line[6:].rstrip("\t")
        elif current and not current.startswith("chestshop/") and line.startswith(("+", "-")):
            body = line[1:].strip()
            if current.endswith((".java", ".kt")):
                if re.search(r"\b(org\.bukkit|io\.papermc|com\.destroystokyo\.paper|net\.kyori\.adventure\.platform\.bukkit)\b|@EventHandler\b", body):
                    flags.setdefault(current, set()).add("Paper dependency")
                if re.search(r"@(Command|Route|Permission)\b|\.literal\(|\.hasPermission\(", body):
                    flags.setdefault(current, set()).add("command or permission")
            elif current.endswith(("/plugin.yml", "/paper-plugin.yml")):
                flags.setdefault(current, set()).add("Paper descriptor")
            elif current.endswith("/config.yml"):
                flags.setdefault(current, set()).add("configuration")
    return flags


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repository", type=Path)
    parser.add_argument("upstream", nargs="?", help="incoming revision, typically upstream/main")
    parser.add_argument("--base", help="previous upstream revision for a post-merge review")
    parser.add_argument("--merge", help="inspect a two-parent merge, upstream second")
    parser.add_argument("--summary", action="store_true", help="show counts, retained paths and verification signals")
    args = parser.parse_args()
    if bool(args.merge) == bool(args.upstream) or (args.merge and args.base):
        parser.error("supply UPSTREAM [--base BASE] or --merge MERGE")

    def git(*command):
        return subprocess.check_output(
            ["git", "-C", args.repository, *command], encoding="utf-8"
        ).strip()

    def resolve(ref):
        return git("rev-parse", "--verify", "--end-of-options", ref + "^{commit}")

    def paths(left, right):
        return set(git("diff", "--no-renames", "--name-only", left, right).splitlines())

    result = None
    before = "HEAD"
    if args.merge:
        parents = git("rev-list", "--parents", "-1", resolve(args.merge)).split()
        if len(parents) != 3:
            parser.error("--merge requires exactly two parents")
        result, before, tip = parents
    else:
        tip = resolve(args.upstream)
        if args.base:
            for row in git("log", "--first-parent", "--merges", "--format=%H %P").splitlines():
                parents = row.split()
                if len(parents) == 3 and parents[2] == tip:
                    result, before, tip = parents
                    break
    base = resolve(args.base) if args.base else git("merge-base", before, tip)
    if args.base and not result:
        print("No matching merge. Overlap shows current differences from upstream only.")
        patched = paths(tip, before)
    else:
        patched = paths(base, before)
    retained = paths(tip, result) - paths(before, result) if result else set()
    # Keep both paths of renames. A retained file may have a separate port.
    changes = git("diff", "--no-renames", "--name-status", base, tip).splitlines()
    print(f"{base[:12]} -> {tip[:12]} ({len(changes)} paths)")
    equivalents = {}
    if retained:
        def blobs(rev):
            for entry in git("ls-tree", "-r", rev).splitlines():
                meta, name = entry.split("\t", 1)
                yield name, meta
        incoming = dict(blobs(tip))
        for name, meta in blobs(result):
            equivalents.setdefault(meta, []).append(name)
    touched = signals(git("diff", "--no-renames", "--no-ext-diff", "-U0", base, tip,
                          "--", "*.java", "*.kt", "*.yml"))
    # Source sets retain some upstream Paper tests on disk but exclude them from compilation.
    exclusions = set()
    for module in ("treasury", "business", "treasury-api-plugin"):
        script = f"{module}/build.gradle.kts"
        revision = result or before
        if git("ls-tree", revision, "--", script):
            for block in re.findall(r"java\.exclude\((.*?)\)", git("show", f"{revision}:{script}"), re.S):
                exclusions.update(f"{module}/src/test/java/{name}" for name in re.findall(r'"([^"]+\.java)"', block))
    counts = Counter()
    for row in changes:
        status, path = row.split("\t", 1)
        category = classify(path, patched)
        counts[category] += 1
        check = verification(path)
        if not args.summary or path in retained or path in touched or check:
            flag = " [kept first parent]" if path in retained else ""
            if check:
                flag += f" [{check}]"
            if path in exclusions:
                flag += " [excluded from NeoForge compilation]"
            if path in touched:
                flag += " [" + ", ".join(sorted(touched[path])) + "]"
            if path in retained and path in incoming:
                matches = equivalents.get(incoming[path], [])
                if len(matches) == 1:
                    flag += f" [identical at {matches[0]}]"
            print(f"{status}  {path}  [{category}]{flag}")
    if args.summary:
        for category, count in counts.most_common():
            print(f"{count:4}  {category}")


if __name__ == "__main__":
    main()
