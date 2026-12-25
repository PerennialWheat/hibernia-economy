"""Report the upstream paths that need review before a NeoForge merge."""

import argparse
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repository", type=Path)
    parser.add_argument("upstream", help="incoming revision, typically upstream/main")
    parser.add_argument("--base", help="previous upstream revision for a post-merge review")
    args = parser.parse_args()

    def git(*command):
        return subprocess.check_output(
            ["git", "-C", args.repository, *command], encoding="utf-8"
        ).strip()

    tip = git("rev-parse", "--verify", "--end-of-options", args.upstream + "^{commit}")
    base = (git("rev-parse", "--verify", "--end-of-options", args.base + "^{commit}")
            if args.base else git("merge-base", "HEAD", tip))
    patched = set(git("diff", "--no-renames", "--name-only", base, "HEAD").splitlines())
    # Show both paths of a rename so a removed platform implementation is visible.
    changes = git("diff", "--no-renames", "--name-status", base, tip).splitlines()
    print(f"{base[:12]} -> {tip[:12]} ({len(changes)} paths)")
    for row in changes:
        status, path = row.split("\t", 1)
        print(f"{status}  {path}  [{classify(path, patched)}]")


if __name__ == "__main__":
    main()
