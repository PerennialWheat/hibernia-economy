"""Inventory the Paper source sets, preserving upstream tests in place.

A related test is a starting point for review, never a claim of equivalent assertions.
The paths in this report are relative to the economy checkout.
"""
import argparse
from collections import Counter
import json
from pathlib import Path
import re
import runpy
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REPORT = runpy.run_path(str(ROOT / "ops/ci-test-report.py"))
ANNOTATION = re.compile(r"@(?:Test|RepeatedTest|ParameterizedTest|TestFactory|TestTemplate)\b")
LIVE = "integration-tests/tests/src/test/java/net/democracycraft/inttests/"
SMOKE = "ops/integration/neoforge-smoke.py"
CLIENTS = "ops/integration/port-smoke.mjs"
HEADLESS = "ops/integration/headless/players.mjs"

# Each group is (next assertion to port, upstream class stems, related active class stems).
# Class names omit the Test suffix. Explicitly review new Gradle exclusions.
GROUPS = {
    "treasury": [
        ("First login and seed idempotency", "FirstPlayerJoinEvent", "ElementsAccountRouting"),
        ("Permission groups, scheduling and salary payouts", "SalaryTask SalaryConfiguration SalaryServiceImpl", ""),
        ("Elements redirects, collisions and authorization", "VaultEconomyAdapter", "ElementsAccountRouting"),
        ("Book navigation and visibility", "WrappedDialog", "WrappedBook WrappedCommand"),
        ("Player and console command outcomes", "GovCommand", "TreasuryCommandGateTable"),
        ("Department spend and rejection paths", "FineCommandAuthorization FineCommand", "FineAccess"),
        ("Transfer receipts, funds and self-payment", "PayCommand", "PayTargetResolver"),
        ("Deployment lifecycle event", "TasklieDeploymentListener", "TasklieDeployment"),
        ("Provider lifetime and stale flags", "FeatureFlagProvider", "common/src/test/java/io/paradaux/common/flags/FeatureFlagRuntimeTest.java"),
        ("Native placeholders and missing-provider fallback",
         "TreasuryPlaceholderExpansion TreasuryPlaceholderHook TreasuryWithoutPlaceholderApi", "TreasuryPlaceholders"),
        ("Atomic config swap and failure rollback", "AtomicConfigurationReload ConfigReloadServiceImpl", ""),
        ("NeoForge tax YAML parsing", "BalanceTaxConfigurationBukkitCtor BalanceTaxConfigurationYaml",
         "BalanceTaxConfiguration"),
        ("Income tax YAML parsing", "SourceIncomeTaxConfigurationBukkitCtor", "SourceIncomeTaxConfiguration"),
        ("Lifecycle startup and failure cleanup", "TreasuryStartup TreasuryStartupFailure", "SchemaMigrator"),
        ("Scheduled resolution audit", "AccountResolutionAuditTask", "AuditServiceImpl"),
    ],
    "business": [
        ("Sender identity and permission boundaries", "CommandActor FinanceCommandGate FirmGate", "BusinessCommandGateTable"),
        ("Firm reads, memo visibility and release", "FirmMemo FirmReleaseNameCommand", ""),
        ("Native firm chat privacy and revocation", "FirmChatService FirmChatWithoutCarbon", "FirmChatPrivacy"),
        ("Command receipts, role checks and ledger", "AccountTransferCommand",
         "FirmTransactionServiceImpl"),
        ("Mandate commands and settlement", "DirectDebitCommands", "DirectDebitServiceImpl"),
        ("Command and inventory menu navigation", "MenuCommands FirmDashboard FirmMenu", "FirmMenuAdapter"),
        ("Wrapped display and visibility", "WrappedDialog", "WrappedCommands"),
        ("Native placeholders and missing-provider fallback",
         "BusinessPlaceholderExpansion BusinessPlaceholderHook BusinessWithoutPlaceholderApi", "BusinessPlaceholders"),
        ("NeoForge config and tax brackets",
         "BalanceTaxConfigurationBukkitCtor BalanceTaxConfiguration BalanceTaxConfigurationYaml FirmConfiguration",
         "FirmBalanceTaxServiceImpl"),
        ("Offline delivery and online handoff", "FirmNotificationServiceImpl", ""),
        ("Player lookup and firm lifecycle", "FirmPlayerServiceImpl", "FirmMembershipRecovery"),
        ("Startup and failed dependency cleanup", "BusinessStartup", ""),
        ("Server thread and message delivery", "BusinessMessages MainThreadAccess", "BusinessMessageKeyAudit"),
    ],
    "treasury-api-plugin": [
        ("Optional dependency startup", "TreasuryAPIModuleSoftDepend", ""),
        ("Operator and player defaults", "TreasuryApiPermissionDefaults", ""),
        ("Scheduling, cancellation and convergence", "GroupReconciliationTask ReconciliationScheduling",
         "DerivedGroupReconciliation ReconciliationDiff"),
        ("LuckPerms candidates and implicit grants", "MembershipCandidates", "NeoForgeMembershipCandidates"),
    ],
}


def live_plan(path, body):
    group = path.removeprefix(LIVE).split("/")[0]
    if group == "chestshop":
        return "legacy ChestShop", "Outside shop parity scope", []
    if group == "support":
        return "harness utility", "Extract portable helpers and validate protocol assumptions", []
    if group == "diag":
        return "diagnostic fixture", "Replace Bukkit diagnostics with server-side observations", []
    if group == "lifecycle":
        return "lifecycle", "Recreate stop, recovery and persistence assertions", [SMOKE]
    if group == "restapi" and Path(path).stem in ("DeveloperAppConfirmTest", "DeveloperAppGateTest"):
        return "protocol client", "Compare preview changes and grant lifecycle across web and game", [
            HEADLESS, "ops/integration/extended.py"]
    if group == "restapi" and Path(path).stem == "TreasuryApiCommandTest":
        return "protocol client", "Compare remaining key scopes and permissions", [HEADLESS, SMOKE]
    if group == "restapi" and Path(path).stem in (
            "BusinessKeyLifecycleTest", "BusinessAccountScopeTest", "PersonalOwnershipKeyTest", "TransactionsTest"):
        return "REST fixture", "Compare remaining account and key lifecycle assertions", [
            HEADLESS, SMOKE, "ops/integration/extended.py", "ops/integration/explorer-history.ts"]
    if group == "restapi":
        if Path(path).name.startswith(("Market", "ShopDirectory")):
            return "Elements market", "Seed Elements registry then assert REST responses", []
        return "REST fixture", "Recreate permissions, database and REST process fixtures", []
    if "MockPlayer" in body or "mockclient" in body:
        links = [CLIENTS] if Path(path).stem in ("BalanceCommandTest", "PayCommandTest") else []
        if Path(path).stem in ("FirstJoinSeedsBalanceTest", "BalanceCommandTest", "PayCommandTest",
                               "ReconnectPersistenceTest", "MultiPlayerTest", "PayCommandRejectionsTest",
                               "TransactionsCommandTest", "FirmCommandsTest", "StaffCommandsTest",
                               "AccountCommandsTest", "CrossFirmIsolationTest"):
            return "protocol client", "Compare remaining Paper assertions with the multiplayer smoke test", [
                *links, HEADLESS, SMOKE]
        return "protocol client", "Adapt scenario to 1.21.1 player interactions", links
    return "server fixture", "Inspect inherited setup, permissions and database assertions", []


def inventory(root):
    rows, problems = [], []
    for module in REPORT["MODULES"]:
        if module.startswith("realty/"):
            continue  # Separate upstream and integration harness.
        groups = GROUPS.get(module, [])
        base = root / module
        src = base / "src/test/java"
        exclusions = REPORT["exclusions"](base)
        ceiling = {"treasury": 23, "business": 25, "treasury-api-plugin": 5}.get(module, 0)
        if len(exclusions) > ceiling:
            problems.append(f"{module} exceeds its reviewed ceiling of {ceiling} excluded tests")
        plans = {}
        for task, names, related in groups:
            for name in names.split():
                if name in plans:
                    raise ValueError(f"Duplicate plan for {module}/{name}")
                plans[name] = task, related.split()
        active = {}
        for file in sorted(src.rglob("*.java")):
            body = file.read_text(encoding="utf8")
            if not ANNOTATION.search(body):
                continue
            if file.relative_to(src).as_posix() not in exclusions:
                path = file.relative_to(root).as_posix()
                active[file.stem.removesuffix("Test")] = path
                rows.append(record(path, body, "active source", "Check JVM report for execution", []))
        for relative in sorted(exclusions):
            file = src / relative
            path = file.relative_to(root).as_posix()
            if not file.is_file():
                problems.append("Stale exclude: " + path)
                continue
            body = file.read_text(encoding="utf8")
            name = file.stem.removesuffix("Test")
            if name not in plans:
                problems.append("Classify new exclusion: " + path)
            task, related = plans.pop(name, ("Needs classification", []))
            links = []
            for key in related:
                if "/" in key:
                    links.append(key)
                elif key not in active:
                    problems.append(f"Review missing or excluded counterpart {module}/{key}Test for {path}")
                else:
                    links.append(active[key])
            if name in ("BusinessStartup", "TreasuryStartup"):
                links.append(SMOKE)
            rows.append(record(path, body, "excluded unit", task, links))
        problems.extend(f"Retire stale plan: {module}/{name}" for name in sorted(plans))

    support = root / "test-support/src/main/java/io/paradaux/hibernia/testsupport"
    for name in ("HiberniaStartupAssertion.java", "StartupLifecycle.java"):
        path = support / name
        rows.append(record(path.relative_to(root).as_posix(), path.read_text(encoding="utf8"),
                           "MockBukkit helper", "Review startup and failure assertions", [SMOKE]))

    for file in sorted((root / "integration-tests").glob("*/src/test/java/**/*.java")):
        body = file.read_text(encoding="utf8")
        if not file.name.endswith("Test.java") and not ANNOTATION.search(body):
            continue
        path = file.relative_to(root).as_posix()
        if path.startswith(LIVE):
            plan = live_plan(path, body)
        else:
            plan = ("harness utility", "Review protocol and test runtime", [])
        rows.append(record(path, body, *plan))
    for row in rows:
        for link in row["related"]:
            if not (root / link).is_file():
                problems.append("Missing evidence path: " + link)
    return rows, problems


def record(path, body, kind, task, related):
    return dict(path=path, category=kind, test_annotations=len(ANNOTATION.findall(body)),
                next_check=task, related=related,
                dependencies=sorted(label for label, pattern in (
                    ("Paper", r"org\.bukkit|io\.papermc|MockBukkit"),
                    ("client", r"MockPlayer|mockclient"), ("console", r"Rcon|RCON"),
                    ("ledger", r"\bLedger\b"), ("LuckPerms", r"LuckPerms|luckperms"),
                ) if re.search(pattern, body)))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", help="Check missing test files against an already merged upstream revision")
    parser.add_argument("--json", type=Path, help="Write a detailed machine-readable report")
    parser.add_argument("--filter", help="Show entries containing this literal text")
    args = parser.parse_args()
    rows, problems = inventory(ROOT)
    if args.base:
        upstream = subprocess.check_output(
            ["git", "rev-parse", "--verify", "--end-of-options", args.base + "^{commit}"],
            cwd=ROOT, text=True).strip()
        modules = [m + "/src/test/java/" for m in REPORT["MODULES"] if not m.startswith("realty/")]
        files = subprocess.check_output(
            ["git", "ls-tree", "-r", "--name-only", upstream, "--", "integration-tests/", *modules],
            cwd=ROOT, text=True).splitlines()
        for path in files:
            if path.endswith("Test.java") and "/src/test/java/" in path and not (ROOT / path).is_file():
                problems.append("Missing upstream test source: " + path)
    if args.json:
        args.json.write_text(json.dumps(dict(tests=rows, problems=problems), indent=2) + "\n", encoding="utf8")
    if args.filter:
        for row in rows:
            if args.filter.lower() in json.dumps(row).lower():
                print(row["path"], "-", row["next_check"], *row["related"])
    print("### Paper test inventory\n")
    print("These are source files. Related tests do not establish behavioral parity.\n")
    for kind, count in sorted(Counter(r["category"] for r in rows).items()):
        print(f"- {kind} · {count}")
    for problem in problems:
        print("    " + problem)
    if problems:
        raise SystemExit("Review the Paper inventory mappings")


if __name__ == "__main__":
    main()
