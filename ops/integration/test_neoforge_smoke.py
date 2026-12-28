"""Offline checks for the server runner. No Minecraft installation or Docker needed."""
import json
from pathlib import Path
import tempfile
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

    def test_players_only_on_disposable_loopback(self):
        for enabled in (False, True):
            with tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                port = SMOKE["configure_server"](root, enabled)
                settings = dict(line.split("=", 1) for line in (root / "server.properties").read_text().splitlines())
                self.assertEqual(settings["server-ip"], "127.0.0.1")
                self.assertEqual(settings["server-port"], str(port))
                self.assertEqual(settings["white-list"], "true")
                self.assertEqual(settings["enforce-whitelist"], "true")
                self.assertEqual(settings["enable-rcon"], "false")
                self.assertEqual(settings["online-mode"], "false" if enabled else "true")
                whitelist = root / "whitelist.json"
                self.assertEqual(whitelist.exists(), enabled)
                if enabled:
                    self.assertGreater(port, 1023)
                    self.assertEqual(json.loads(whitelist.read_text()), [
                        {"name": "SmokeAda", "uuid": "d8041446-e3ea-325d-b90e-c301ce406f1f"},
                        {"name": "SmokeBo", "uuid": "0ea12b72-d8f6-3859-a9a3-946565ad4852"},
                    ])

    def test_payments_require_exact_postings_even_when_totals_match(self):
        ada, bo = [p["uuid"] for p in SMOKE["identities"]()]
        balances = f"{ada}\t10047.66\n{bo}\t9902.34"
        grant = "Treasury-Core\tInitial player funds"
        payment = "Treasury-Pay\tPayment from SmokeAda to SmokeBo: Test11C"
        purchase = f"ChestShop\tSmokeBo bought x1 Diamond from {ada}"
        rows = [
            f"2\t3\t1\t{grant}\tstarting-balances\t-10000.00",
            f"2\t4\t7\t{grant}\t{ada}\t10000.00",
            f"1\t1\t1\t{grant}\tstarting-balances\t-10000.00",
            f"1\t2\t6\t{grant}\t{bo}\t10000.00",
            f"3\t5\t7\t{payment}\t{ada}\t-12.34",
            f"3\t6\t6\t{payment}\t{bo}\t12.34",
            f"4\t7\t7\tBusinessPlugin\tBusiness deposit: Invoice 42\t{ada}\t-75.00",
            "4\t8\t8\tBusinessPlugin\tBusiness deposit: Invoice 42\tMapleWorks Corporate Account\t75.00",
            f"5\t9\t7\tBusinessPlugin\tBusiness withdrawal\t{ada}\t25.00",
            "5\t10\t8\tBusinessPlugin\tBusiness withdrawal\tMapleWorks Corporate Account\t-25.00",
            f"6\t11\t6\t{purchase}\t{bo}\t-10.00",
            f"6\t12\t7\t{purchase}\t{ada}\t10.00",
            f"7\t13\t6\trealty\tPlot Purchase: testplot\t{bo}\t-100.00",
            f"7\t14\t7\trealty\tPlot Purchase: testplot\t{ada}\t100.00",
        ]

        def verify(entries, forbidden="0", count="7"):
            replies = iter([balances, forbidden, "\n".join(entries), count])
            return SMOKE["check_payments"](lambda _: next(replies))

        self.assertEqual(verify(rows), "\n".join(rows))
        for bad in (rows[:-1], rows + rows[-2:], [row.replace("MapleWorks", "PineWorks") for row in rows],
                    [row.replace("Treasury-Pay", "Other") for row in rows]):
            with self.assertRaises(RuntimeError):
                verify(bad)
        with self.assertRaises(RuntimeError):
            verify(rows, forbidden="1")
        with self.assertRaises(RuntimeError):
            verify(rows, count="4")

    def test_firm_and_key_ownership(self):
        ada, bo = [p["uuid"] for p in SMOKE["identities"]()]
        firms = (f"MapleWorks\t{ada}\tMapleWorks Corporate Account\t1\t50.00\n"
                 f"MapleWorks\t{ada}\tReserve\t0\t0.00\nPineWorks\t{bo}\tPineWorks Corporate Account\t1\t0.00")
        staff = f"{bo}\t0"
        keys = f"PERSONAL\t{ada}\t1\t1\t{ada}\t-\nBUSINESS\t{ada}\t1\t1\t-\tMapleWorks"

        def verify(accounts, employees, credentials):
            replies = iter([accounts, employees, credentials])
            SMOKE["check_firms_and_keys"](lambda _: next(replies))

        verify(firms, staff, keys)
        for bad in (keys.replace(ada, bo), keys.replace("MapleWorks", "PineWorks"),
                    keys.replace("\t1\t1", "\t0\t1"), keys.replace("\t1\t1", "\t1\t0")):
            with self.assertRaises(RuntimeError):
                verify(firms, staff, bad)
        with self.assertRaises(RuntimeError):
            verify(firms.replace("50.00", "0.00"), staff, keys)
        with self.assertRaises(RuntimeError):
            verify(firms, staff.replace("\t0", "\t1"), keys)

    def test_market_requires_matching_sale_stock_and_title(self):
        ada, bo = [p["uuid"] for p in SMOKE["identities"]()]
        shop = f"{ada}\tDIAMOND\t10.00\t15\t1\t33\t201\t34"
        sale = f"{ada}\t{bo}\tBUY\tDIAMOND\t1\t10.00\t0.00\t15\t1\tChestShop\t33\t201\t34"
        title = f"testplot\t{bo}\tGovSecurity\t1\tBUY\t100\t1\t1"

        def verify(registry=shop, receipt=sale, deed=title):
            replies = iter([registry, receipt, deed])
            SMOKE["check_market"](lambda _: next(replies))

        verify()
        for bad in (shop.replace("15", "16"), shop.replace(ada, bo), ""):
            with self.assertRaises(RuntimeError):
                verify(registry=bad)
        for bad in (sale.replace("ChestShop", "NULL"), sale.replace(bo, ada), sale + "\n" + sale):
            with self.assertRaises(RuntimeError):
                verify(receipt=bad)
        for bad in (title.replace(bo, ada), title.replace("100", "90"), title + "\n" + title):
            with self.assertRaises(RuntimeError):
                verify(deed=bad)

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
