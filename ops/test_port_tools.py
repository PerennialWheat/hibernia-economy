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

    def test_contracts(self):
        scan = CHECK["contracts"]
        old = scan(['base:A.java:@Command({"pay", "p"})', 'base:A.java: @Route("")',
                    'base:B.java:@Route("")'])
        new = scan(['HEAD:A.java:@Command("pay")', 'HEAD:B.java:@Route("")'])
        self.assertEqual(set(old - new), {("A.java", "Command", "p"), ("A.java", "Route", "")})


if __name__ == "__main__":
    unittest.main()
