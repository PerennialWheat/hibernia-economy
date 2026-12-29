"""Build a local rolling NeoForge candidate from the five pinned checkouts (Python 3.11+)."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import tempfile
import tomllib
from zipfile import ZipFile, ZIP_DEFLATED

PORT = runpy.run_path(str(Path(__file__).with_name("port-check.py")))
ROOT = PORT["ROOT"]
git = PORT["git"]
REPOS = {"hibernia-economy": ROOT, **{m: ROOT / m for m in PORT["MODULES"]},
         **{e: ROOT.parent / e for e in PORT["ELEMENTS"]}}
ECONOMY = {"business": "business", "treasury": "treasury", "treasuryapi": "treasury-api-plugin"}
DOCS = ("NEOFORGE.md", "NEOFORGE-AUDIT.md", "NEOFORGE-CHECKLIST.md", "NEOFORGE-DEPLOY.md")


def revisions():
    pins = PORT["pins"](ROOT)
    result = {}
    for name, repo in REPOS.items():
        if Path(git(repo, "rev-parse", "--show-toplevel")).resolve() != repo.resolve():
            raise ValueError(f"Missing checkout: {repo}")
        head = git(repo, "rev-parse", "HEAD")
        if repo != ROOT and pins.get(name) != head:
            raise ValueError(f"{name} is not at the pinned revision")
        # Ignore unrelated local notes, but never package untracked build inputs.
        extra = git(repo, "ls-files", "--others", "--exclude-standard").splitlines()
        if git(repo, "status", "--porcelain", "-uno") or any(
                "/src/" in f"/{p}" or p.startswith(("gradle/", "build-logic/", "buildSrc/")) or p.endswith((".gradle", ".kts", ".properties", ".toml", ".java", ".kt"))
                for p in extra):
            raise ValueError(f"Commit or set aside local changes in {repo}")
        result[name] = head
    return result


def build():
    for name, task in (("Elements-Vault", ":jar"), ("Elements-Economy", ":jarJar"),
                       ("hibernia-economy", "release"), ("realty", ":realty-neoforge:build")):
        repo = REPOS[name]
        wrapper = [str(repo / "gradlew.bat")] if os.name == "nt" else ["sh", "gradlew"]
        subprocess.run([*wrapper, task], cwd=repo, check=True)


def artifacts():
    for mod, stem in ECONOMY.items():
        yield mod, ROOT / "release", stem
    yield "realty", ROOT / "realty/realty-neoforge/build/libs", "realty"
    for name in PORT["ELEMENTS"]:
        repo = REPOS[name]
        props = dict(re.findall(r"^(mod_version|mod_id|minecraft_version)=(.+)$",
                                (repo / "gradle.properties").read_text().strip(), re.M))
        mod = name.lower().replace("-", "_")
        if props["mod_id"] != mod or props["minecraft_version"] != "1.21.1":
            raise ValueError(f"Unexpected default target for {name}")
        yield mod, repo / "build/libs", mod + "-" + props["mod_version"] + ".jar"


def validate(metadata, mod, revision):
    [entry] = metadata["mods"]
    version = entry["version"]
    targets = [d["versionRange"] for d in metadata["dependencies"][mod] if d["modId"] == "minecraft"]
    if entry["modId"] != mod or targets not in (["[1.21.1]"], ["[1.21.1,1.21.2)"]):
        raise ValueError(f"Wrong mod or game target for {mod}")
    if mod == "realty":
        required = {dep["modId"] for dep in metadata["dependencies"][mod]
                    if dep["type"] == "required" and dep["side"] in ("BOTH", "SERVER")}
        if not {"worldguard", "worldedit"} <= required:
            raise ValueError("Realty requires WorldGuard and WorldEdit at server startup")
    if mod in ECONOMY and not version.endswith("-g" + revision[:12]):
        raise ValueError(f"Stale {mod} version {version}")
    return version


def assemble(refs):
    revision = refs["hibernia-economy"]
    files = {name: (ROOT / name).read_bytes() for name in DOCS}
    files["revisions.json"] = (json.dumps(refs, indent=2) + "\n").encode()
    for name in ("hibernia-economy", *PORT["ELEMENTS"]):
        license_name = "LICENSE.md" if name == "hibernia-economy" else "LICENSE"
        files[f"licenses/{name}/{license_name}"] = (REPOS[name] / license_name).read_bytes()
    versions = set()
    for mod, directory, stem in artifacts():
        pattern = stem if stem.endswith(".jar") else stem + "-[0-9]*.jar"
        candidates = list(directory.glob(pattern))
        if len(candidates) != 1:
            raise ValueError(f"Expected exactly one {directory / pattern}, got {candidates}")
        jar = candidates[0]
        with ZipFile(jar) as z:
            version = validate(tomllib.loads(z.read("META-INF/neoforge.mods.toml").decode()), mod, revision)
            if jar.name != f"{ECONOMY.get(mod, mod)}-{version}.jar":
                raise ValueError(f"Filename and metadata differ: {jar}")
            if mod in ECONOMY:
                versions.add(version)
            if mod in ECONOMY or mod == "realty":
                files[f"templates/{mod}/config.yml"] = z.read("config.yml")
        files["mods/" + jar.name] = jar.read_bytes()
    if len(versions) != 1:
        raise ValueError("Mixed economy versions")
    files["SHA256SUMS"] = "".join(f"{sha256(data).hexdigest()}  {path}\n"
                                  for path, data in sorted(files.items())).encode()
    return files


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=ROOT.parent)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--package-built", action="store_true",
                      help="Package artifacts from the current clean CI build without a second Gradle run")
    mode.add_argument("--verify-built", action="store_true",
                      help="Check existing CI outputs without rebuilding or writing a release")
    args = parser.parse_args()
    refs = revisions()
    if args.verify_built:
        for path in assemble(refs):
            if path.startswith("mods/"):
                print("Verified", path)
        return
    name = f"Hibernia-NeoForge-1.21.1-rc-g{refs['hibernia-economy'][:12]}.zip"
    args.output.mkdir(parents=True, exist_ok=True)
    target = args.output / name
    checksum = target.with_suffix(".zip.sha256")
    if target.exists() or checksum.exists():
        parser.error("Candidate exists. Choose another --output directory.")
    if not args.package_built:
        build()
    files = assemble(refs)
    if revisions() != refs:
        raise ValueError("Revision changed during build")
    with tempfile.TemporaryDirectory(dir=args.output) as tmp:
        stage = Path(tmp) / name
        with ZipFile(stage, "w", compression=ZIP_DEFLATED) as z:
            for path, data in sorted(files.items()):
                z.writestr(path, data)
        with ZipFile(stage) as z:
            if any(z.read(path) != data for path, data in files.items()):
                raise ValueError("Archive verification failed")
        digest = sha256(stage.read_bytes()).hexdigest()
        with target.open("xb") as out:
            out.write(stage.read_bytes())
        with checksum.open("x", encoding="ascii", newline="\n") as out:
            out.write(f"{digest}  {name}\n")
    print(f"{digest}  {target}")


if __name__ == "__main__":
    main()
