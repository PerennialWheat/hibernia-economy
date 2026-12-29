"""Offline tests with a throwaway Git repository."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest

OPS = Path(__file__).resolve().parent
CHECK = runpy.run_path(str(OPS / "port-check.py"))
PERMISSIONS = runpy.run_path(str(OPS / "check-permissions.py"))


class PermissionTests(unittest.TestCase):
    def test_swapped_permission_keeps_same_literals_but_changes_route(self):
        scan = PERMISSIONS["bindings"]
        before = '@Permission("admin")\n@Route("edit")\npublic void edit() {}\n@Route("list")\n'
        after = '@Route("edit")\npublic void edit() {}\n@Permission("admin")\n@Route("list")\n'
        self.assertEqual(sum((scan(before) - scan(after)).values()), 2)

    def test_operator_and_explicit_only_are_distinct(self):
        compare = PERMISSIONS["compare"]
        baseline = {"manage": "op", "issue": "false", "view": "true"}
        self.assertEqual(list(compare(baseline, {"view"}, {"issue"})), [])
        self.assertEqual(len(list(compare(baseline, {"view", "manage"}, set()))), 2)


class PortTests(unittest.TestCase):
    def git(self, *args):
        return subprocess.check_output(["git", "-C", self.repo, *args], encoding="utf8").strip()

    def commit(self, message, **files):
        for name, body in files.items():
            (self.repo / name).write_text(body, encoding="utf8")
        self.git("add", ".")
        self.git("commit", "-qm", message)
        return self.git("rev-parse", "HEAD")

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.repo = Path(temp.name)
        self.git("init", "-q", "-b", "fork")
        self.git("config", "user.name", "Test")
        self.git("config", "user.email", "test@example.invalid")
        self.git("config", "commit.gpgsign", "false")
        self.base = self.commit("base", shared="old", custom="old", identical="old")

    def test_divergence_scan_before_and_after_merge(self):
        reviewed = self.commit("override", shared="port", custom="fork")
        row = f"| repo | `{self.base}` | `{reviewed}` |"
        refs = CHECK["audit_refs"](row, "repo")
        self.assertEqual(refs, (self.base, reviewed))
        with self.assertRaises(ValueError):
            CHECK["audit_refs"](row + "\n" + row, "repo")
        self.git("checkout", "--quiet", "--detach", self.base)
        tip = self.commit("upstream", shared="replacement", identical="new")
        self.git("checkout", "-q", "fork")
        scan = CHECK["divergence_review"]
        self.assertEqual(list(scan(self.repo, *refs, self.base, tip).values()),
                         [set(), set(), set(), set(), {"shared"}])
        self.git("merge", "--quiet", "-s", "ours", tip, "-m", "retain overrides")
        self.commit("follow up", custom="old", new="adapter", identical="new")
        self.assertEqual(list(scan(self.repo, *refs, tip, tip).values()),
                         [{"shared"}, {"shared"}, {"new"}, {"custom"}, set()])
        self.commit("port shared", shared="ported fix")
        report = scan(self.repo, *refs, tip, tip)
        self.assertFalse(report["unchanged overrides despite integrated upstream edits"])
        with self.assertRaises(ValueError):
            scan(self.repo, tip, reviewed, tip, tip)

    def test_summary_includes_clean_test_workflow_and_migration_changes(self):
        for folder in ("treasury/src/test/java", ".github/workflows", "db/migration"):
            (self.repo / folder).mkdir(parents=True, exist_ok=True)
        fork = self.commit("exclude fixture", **{"treasury/build.gradle.kts": 'java.exclude("PayTest.java")'})
        self.git("checkout", "--quiet", "--detach", self.base)
        tip = self.commit("checks", **{"treasury/src/test/java/PayTest.java": "class PayTest {}",
                                      ".github/workflows/example.yml": "name: checks",
                                      "db/migration/V2__new.sql": "SELECT 1;", "sample.test.ts": "test()"})
        self.git("checkout", "--quiet", "--detach", fork)
        report = self.review(tip, "--summary")
        for label in ("excluded from NeoForge compilation", "review CI coverage", "check migration", "sample.test.ts"):
            self.assertIn(label, report)

    def test_ci_evidence_distinguishes_excluded_skipped_and_nested(self):
        inventory = runpy.run_path(str(OPS / "ci-test-report.py"))["inventory"]
        (self.repo / "build.gradle.kts").write_text('java.exclude("org/Paper.java")')
        sources = self.repo / "src/test/java/org"
        sources.mkdir(parents=True)
        for name in ("Paper", "Nested", "Skipped", "Absent"):
            (sources / (name + ".java")).write_text("package org;\n@Test")
        results = self.repo / "build/test-results/test"
        results.mkdir(parents=True)
        (results / "TEST-sample.xml").write_text(
            '<testsuite><testcase classname="org.Nested$Group"/>'
            '<testcase classname="org.Skipped"><skipped/></testcase></testsuite>')
        self.assertEqual(inventory(self.repo), (2, 1, 0, 1, ["org.Absent", "org.Skipped"]))

    def test_ci_rejects_missing_suite_even_if_other_suites_ran(self):
        from unittest.mock import patch
        report = runpy.run_path(str(OPS / "ci-test-report.py"))
        main = report["main"]
        for module in ("treasury", "business", "treasury-api-plugin"):
            with self.subTest(module=module), patch.dict(main.__globals__, {
                "MODULES": (module,), "inventory": lambda _: (12, 0, 0, 0, ["org.Absent"])
            }), patch("builtins.print"), self.assertRaisesRegex(SystemExit, "org.Absent"):
                main()

    def test_paper_plans_reference_real_sources_and_classify_new_exclusions(self):
        from unittest.mock import patch

        paper = runpy.run_path(str(OPS / "paper-inventory.py"))
        root = OPS.parent
        rows, problems = paper["inventory"](root)
        for row in rows:
            if row["category"] == "excluded unit":
                self.assertEqual(row["test_annotations"], len(row["cases"]))
                self.assertTrue(all(case["line"] > 0 and case["method"] for case in row["cases"]), row["path"])
        self.assertEqual([], problems)
        self.assertEqual(len(rows), len({row["path"] for row in rows}))
        by_path = {Path(row["path"]).name: row for row in rows}
        self.assertEqual(by_path["HopperBenchmarkRun.java"]["category"], "legacy ChestShop")
        self.assertEqual(by_path["MarketFirstTradeTest.java"]["category"], "Elements market")
        self.assertIn("NeoForgeMembershipCandidatesTest.java",
                      by_path["MembershipCandidatesTest.java"]["related"][0])
        exclusions = paper["REPORT"]["exclusions"]

        def with_extra(module):
            current = exclusions(module)
            if module.name == "treasury":
                current.add("io/paradaux/treasury/elements/ElementsAccountRoutingTest.java")
            return current

        with patch.dict(paper["REPORT"], exclusions=with_extra):
            _, problems = paper["inventory"](root)
        self.assertTrue(any("Classify new exclusion" in msg for msg in problems))
        self.assertTrue(any("missing or excluded counterpart" in msg for msg in problems))

    def review(self, *args):
        return subprocess.check_output([sys.executable, OPS / "review-upstream.py",
                                        self.repo, *args], encoding="utf8")

    def test_merge(self):
        self.commit("port", custom="ours", identical="adopted")
        self.git("checkout", "-qb", "incoming", self.base)
        tip = self.commit("incoming", custom="theirs", identical="adopted", shared="new", V1="sql")
        self.git("checkout", "-q", "fork")
        self.assertIn("custom  [reconcile fork changes]", self.review(tip))
        self.git("merge", "--no-commit", "-Xours", tip)
        self.git("mv", "V1", "V2")
        merge = self.commit("merge")
        self.commit("later", shared="another edit")
        output = self.review("--merge", merge)
        self.assertEqual(output, self.review(tip, "--base", self.base))
        self.assertIn("shared  [verify shared source and tests]", output)
        self.assertIn("custom  [reconcile fork changes] [kept first parent]", output)
        self.assertIn("[identical at V2]", output)
        summary = self.review("--merge", merge, "--summary")
        self.assertNotIn("identical  [", summary)
        self.assertEqual(summary.count("[kept first parent]"), 2)

    def test_mirror(self):
        name = "src/main/java/Test.java"
        for prefix in ("", "versions/common/"):
            (self.repo / (prefix + name)).parent.mkdir(parents=True)
        base = self.commit("pair", **{name: "a", "versions/common/" + name: "b"})
        self.commit("one side", **{name: "changed"})
        output = StringIO()
        with redirect_stdout(output):
            CHECK["mirror_check"](self.repo, base)
        self.assertIn("one-sided edit: " + name, output.getvalue())

    def test_local_links(self):
        (self.repo / "example.md").write_text(
            "[`file`](shared#title) [missing](absent.md) [site](/docs/page)\n"
            "```\n[example](not-a-link.md)\n```\n", encoding="utf8")
        with redirect_stdout(StringIO()):
            self.assertEqual(CHECK["docs_check"](self.repo), 1)

    def test_impact_finds_platform_code_in_shared_file(self):
        self.git("checkout", "-qb", "incoming", self.base)
        tip = self.commit("event", **{"Common.java": "import org.bukkit.Bukkit;\n@Permission(\"firm.use\")"})
        self.git("checkout", "-q", "fork")
        report = self.review(tip, "--summary")
        self.assertIn("Paper dependency", report)
        self.assertIn("command or permission", report)

    def test_nested_settings_skip_scalar_text(self):
        paths = CHECK["settings"]("db:\n  enabled: true # note\n  text: |\n    fake: example\nother: 3")
        self.assertEqual(paths[("db", "enabled")], "true")
        self.assertEqual(paths[("other",)], "3")
        self.assertFalse(any("fake" in key for key in paths))

    def test_release_identity_and_target(self):
        validate = runpy.run_path(str(OPS / "package-release.py"))["validate"]
        meta = {"mods": [{"modId": "treasury", "version": "dev-gabcdef123456"}],
                "dependencies": {"treasury": [{"modId": "minecraft", "versionRange": "[1.21.1]"}]}}
        self.assertEqual(validate(meta, "treasury", "abcdef1234567"), "dev-gabcdef123456")
        with self.assertRaises(ValueError):
            validate(meta, "treasury", "111111111111")
        meta["dependencies"]["treasury"][0]["versionRange"] = "[1.21.11]"
        with self.assertRaises(ValueError):
            validate(meta, "treasury", "abcdef1234567")

    def test_realty_region_dependencies(self):
        validate = runpy.run_path(str(OPS / "package-release.py"))["validate"]
        deps = [{"modId": name, "type": "required", "side": "BOTH", "versionRange": "[1.21.1]"}
                for name in ("minecraft", "worldguard", "worldedit")]
        meta = {"mods": [{"modId": "realty", "version": "dev"}], "dependencies": {"realty": deps}}
        self.assertEqual(validate(meta, "realty", ""), "dev")
        for dep in deps[1:]:
            for field, invalid in (("type", "optional"), ("side", "CLIENT")):
                original = dep[field]
                dep[field] = invalid
                with self.assertRaisesRegex(ValueError, "WorldGuard"):
                    validate(meta, "realty", "")
                dep[field] = original

    def test_contracts(self):
        scan = CHECK["contracts"]
        old = scan(['base:A.java:@Command({"pay", "p"})', 'base:A.java: @Route("")',
                    'base:B.java:@Route("")'])
        new = scan(['HEAD:A.java:@Command("pay")', 'HEAD:B.java:@Route("")'])
        self.assertEqual(set(old - new), {("A.java", "Command", "p"), ("A.java", "Route", "")})


if __name__ == "__main__":
    unittest.main()
