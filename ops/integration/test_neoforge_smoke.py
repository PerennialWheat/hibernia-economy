"""Offline checks for the server runner. No Minecraft installation or Docker needed."""
from pathlib import Path
import runpy
import unittest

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
