"""Offline checks for the server runner. No Minecraft installation or Docker needed."""
from pathlib import Path
import runpy
import unittest
from unittest.mock import patch

SMOKE = runpy.run_path(str(Path(__file__).with_name("neoforge-smoke.py")))


class ServerSmokeTest(unittest.TestCase):
    def test_template_isolation(self):
        for mod in ("business", "treasury", "treasury-api-plugin", "realty/realty-neoforge"):
            path = SMOKE["ROOT"] / mod / "src/main/resources/config.yml"
            config = SMOKE["configure"](path.read_text(encoding="utf8"), "52423", "scratch-only")
            for expected in ("host: 127.0.0.1", "port: 52423", "database: economy_smoke",
                             "username: smoke", "password: scratch-only"):
                self.assertIn("  " + expected + "\n", config)
            if mod == "treasury":
                self.assertIn('    password: ""', config)
            if mod == "treasury-api-plugin":
                self.assertIn("jwt-secret: base64:", config)
        with self.assertRaises(ValueError):
            SMOKE["configure"]("database:\n  host: localhost", "52423", "test")

    def test_db_cleanup_on_failed_probe(self):
        with patch("subprocess.run") as run, patch("subprocess.check_output", return_value="0.0.0.0:1234"):
            with self.assertRaisesRegex(RuntimeError, "loopback"):
                with SMOKE["scratch_db"]():
                    self.fail("unsafe binding accepted")
            create, cleanup = run.call_args_list
            name = create.args[0][create.args[0].index("--name") + 1]
            self.assertIn("127.0.0.1::3306", create.args[0])
            self.assertEqual(cleanup.args[0], ["docker", "rm", "-f", name])

    def test_java_does_not_inherit_database_overrides(self):
        with patch.dict("os.environ", {"TREASURY_DB_HOST": "outside", "JAVA_TOOL_OPTIONS": "-Dbad=true"}):
            env = SMOKE["java_env"]()
        self.assertNotIn("TREASURY_DB_HOST", env)
        self.assertNotIn("JAVA_TOOL_OPTIONS", env)

    def test_exit_code_alone_cannot_prove_startup(self):
        verify = SMOKE["verify_console"]
        with self.assertRaises(RuntimeError):
            verify("Stopping server\nAll dimensions are saved", True)
        text = """Treasury enabled (NeoForge port 1)
Business enabled (NeoForge port 1)
TreasuryAPI enabled (NeoForge port 1)
Realty backend ready (database test, Treasury economy connected)
Starting Minecraft server on 127.0.0.1:0
Primary currency: Dollars (treasury:credits)
Shop sale handler added by another mod: treasury:chestshop_ledger
Economy provider: Elements: Economy
HIBERNIA_SMOKE_READY
Stopping server
All dimensions are saved
Storage saved and closed.
"""
        verify(text, False)
        unresolved = ("SEVERE: default-freehold-authority could not be resolved: "
                      "'GovSecurity' (party.unknown-account); type: government")
        verify(text + unresolved, True)
        with self.assertRaises(RuntimeError):
            verify(text + unresolved, False)
        for error in ("SEVERE: failed to start", "[Server thread/ERROR] bad", "NoClassDefFoundError"):
            with self.assertRaises(RuntimeError):
                verify(text + error, True)
