"""Optional isolated storage and process-loss checks for neoforge-smoke.py."""
from contextlib import contextmanager
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import shutil
import subprocess as sp
import tempfile
import time
from urllib.request import urlopen
from uuid import UUID
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
CREATE = "https://cdn.modrinth.com/data/LNytGWDc/versions/UjX6dr61/create-1.21.1-6.0.10.jar"
CREATE_SHA = "ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a"


@contextmanager
def snapshot(root):
    # Each destructive scenario gets a private copy of a clean, stopped fixture.
    # Only the installed runtime jars are shared read-only.
    with tempfile.TemporaryDirectory(prefix="hibernia-scenario-", dir=root.parent) as temp:
        work = Path(temp)
        for directory in ("world", "config", "mods", "defaultconfigs", "elements_economy"):
            if (root / directory).exists():
                shutil.copytree(root / directory, work / directory)
        for name in ("server.properties", "eula.txt", "whitelist.json", "usercache.json"):
            shutil.copy2(root / name, work / name)
        shutil.copytree(root / "libraries", work / "libraries", copy_function=os.link)
        yield work


def create_fixture(work, env):
    # No players are needed in this copy. Create requires the full modded handshake.
    (work / "server.properties").write_text(
        re.sub(r"(?m)^server-port=\d+$", "server-port=0", (work / "server.properties").read_text()))
    with urlopen(CREATE, timeout=90) as response:
        data = response.read()
    if sha256(data).hexdigest() != CREATE_SHA:
        raise ValueError("Unexpected Create 6.0.10 checksum")
    (work / "mods/create.jar").write_bytes(data)
    # Use installed server classes. Never add a test mod to a release or source installation.
    cp = os.pathsep.join(p.as_posix() for p in [
        *(work / "libraries").rglob("*.jar"), *(work / "mods").glob("elements_*.jar")
    ])
    args = work / "javac.args"
    args.write_text('-proc:none -classpath "' + cp + '"', encoding="utf8")
    sp.run(["javac", "@" + str(args), "-d", str(work), str(HERE / "fixtures/CreateStock.java")],
           env=env, timeout=60, check=True)
    with ZipFile(work / "mods/hibernia_stock_probe.jar", "w") as jar:
        jar.writestr("META-INF/neoforge.mods.toml", """
modLoader="javafml"
loaderVersion="[4,)"
license="All Rights Reserved"
[[mods]]
modId="hibernia_stock_probe"
version="1"
displayName="Disposable stock probe"
""")
        probe = "hibernia/fixture/CreateStock.class"
        jar.write(work / probe, probe)


def verify_create(root, env, running_server, verify_console, check_market, sql):
    with snapshot(root) as work:
        create_fixture(work, env)
        for first in (True, False):
            with running_server(work) as (_, send, wait):
                wait("Create 6.0.10 initializing", 5)
                wait("[Server] CREATE_CHUNK", 30, probe="execute if loaded 37 201 34 run say CREATE_CHUNK")
                if first:
                    # A shop unlink leaves the old chest registered. Use a fresh position
                    # so the replacement guard cannot mistake our vault for that chest.
                    send("setblock 37 200 34 hopper")
                    send("setblock 37 202 34 hopper")
                    send("setblock 37 201 34 create:item_vault{Length:1,Size:1}")
                wait("SMOKE_CREATE_LINKED" if first else "SMOKE_CREATE_RESTORED", 30)
                send("item replace block 33 201 34 container.0 with minecraft:diamond 15")
                send("item replace block 37 202 34 container.0 with minecraft:diamond 5")
                wait("[Server] CREATE_RESTOCKED", 40, probe=(
                    'execute if block 37 201 34 create:item_vault '
                    'if data block 33 201 34 Items[{id:"minecraft:diamond",count:20}] '
                    'unless data block 37 202 34 Items[0] unless data block 37 200 34 Items[0] '
                    'unless data block 33 200 34 Items[0] run say CREATE_RESTOCKED'))
                send("execute if score fixture smoke matches 11 run say HIBERNIA_SMOKE_READY")
                send("save-all flush")
            verify_console((work / "console.log").read_text(encoding="utf8", errors="replace"), False)
            check_market(sql)
            print("Create vault restock passed", "before" if first else "after", "restart", flush=True)


def wait_file(path, process, timeout=25):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"Debugger exited before {path.name}")
        if path.is_file() and (value := path.read_text().strip()):
            return value
        time.sleep(.1)
    raise TimeoutError(f"Never reached {path.name}")


@contextmanager
def process(args, work, env):
    with sp.Popen(args, cwd=work, env=env) as child:
        try:
            yield child
        finally:
            if child.poll() is None:
                child.kill()


def crash(work, env, running_server, stage, driver):
    # The test JVM connects out to a one-use loopback debugger. No production hooks.
    with process(["java", "--add-modules", "jdk.jdi", str(HERE / "fixtures/CrashGate.java"), stage],
                 work, env) as gate:
        address = wait_file(work / "gate.address", gate)
        port = int(address.rsplit(":", 1)[1])
        option = f"-agentlib:jdwp=transport=dt_socket,server=n,suspend=y,address=127.0.0.1:{port}"
        with running_server(work, [option]) as (server, send, wait):
            with process([*driver, "crash"], work, env) as buyer:
                wait("<SmokeBo> SMOKE_CRASH_READY", 25, buyer)
                send("save-off")
                send("tp SmokeBo 34.5 201 32.5 26.565 28")
                send('tellraw SmokeBo "SMOKE_CRASH_GO"')
                target = wait_file(work / "gate.hit", gate)
                print(f"Suspended at {target} before delivery", flush=True)
                buyer.kill()
                server.kill()
                server.wait(timeout=20)


def intent(work, buyer, seller):
    directory = work / "config/treasury/pending-deliveries"
    files = list(directory.glob("*.json"))
    if len(files) != 1:
        raise RuntimeError(f"Expected one interrupted physical trade, found {len(files)}")
    record = json.loads(files[0].read_text(encoding="utf8"))
    trade = str(UUID(record["id"]))
    if (files[0].stem != trade or record["customer"] != buyer or not record["purchase"]
            or record["owner"] != seller or record["amount"] != "10.00" or not record["shop"]
            or record["readOnlyReservation"] or record["quantity"] != 1 or "minecraft:diamond" not in record["item"]):
        raise RuntimeError("Wrong trade in interrupted delivery journal")
    return trade


def check_crash(sql, stage, trade, buyer, seller):
    # The fixture already has one delivered sale. Only the paid crash may add another.
    paid = int(stage == "paid")
    counts = sql("SELECT COUNT(*) FROM ledger_txns; SELECT COUNT(*) FROM ledger_postings; "
                 "SELECT COUNT(*) FROM chestshop_sale;")
    if counts.splitlines() != [str(10 + paid), str(20 + 2 * paid), str(1 + paid)]:
        raise RuntimeError(f"Unexpected ledger or receipt count after {stage} interruption: {counts}")
    balances = sql(f"""
        SELECT LOWER(bin_to_uuid(a.owner_uuid_bin)), b.balance
        FROM accounts a JOIN account_balances_mat b USING(account_id)
        WHERE a.account_type='PERSONAL' AND a.owner_uuid_bin IN
            (uuid_to_bin('{UUID(buyer)}'), uuid_to_bin('{UUID(seller)}'));
    """)
    expected_balances = [buyer + ("\t9882.34" if paid else "\t9892.34"),
                         seller + ("\t10067.66" if paid else "\t10057.66")]
    if sorted(balances.splitlines()) != sorted(expected_balances):
        raise RuntimeError(f"Incorrect balances after {stage} interruption: {balances}")
    sale = sql(f"""
        SELECT LOWER(bin_to_uuid(a.owner_uuid_bin)), p.amount, s.material, s.quantity, s.total_price
        FROM chestshop_sale s JOIN ledger_postings p USING(txn_id) JOIN accounts a USING(account_id)
        WHERE s.elements_trade_id=uuid_to_bin('{UUID(trade)}');
    """)
    expected = [f"{buyer}\t-10.00\tDIAMOND\t1\t10.00", f"{seller}\t10.00\tDIAMOND\t1\t10.00"] if paid else []
    if sorted(sale.splitlines()) != sorted(expected):
        raise RuntimeError(f"Unexpected payment for interrupted trade {trade}: {sale}")


def verify_crash(root, env, running_server, verify_console, sql, port, players, stage):
    seller, buyer, _ = [p["uuid"] for p in players]
    driver = ["node", str(HERE / "headless/players.mjs"), str(port)]
    with snapshot(root) as work:
        crash(work, env, running_server, stage, driver)
        trade = intent(work, buyer, seller)
        check_crash(sql, stage, trade, buyer, seller)
        with running_server(work) as (_, send, wait):
            wait(f"Settlement = {stage}. No automatic delivery.", 10)
            send("execute if score fixture smoke matches 11 run say HIBERNIA_SMOKE_READY")
            with process([*driver, "recover"], work, env) as client:
                wait("<SmokeBo> SMOKE_CRASH_READY", 25, client)
                send("tp SmokeBo 34.5 201 32.5 26.565 28")
                send('tellraw SmokeBo "SMOKE_CRASH_GO"')
                wait("<SmokeBo> SMOKE_HELD", 25, client)
                send("execute store result score owned smoke run clear SmokeBo diamond 0")
                send('execute if score owned smoke matches 1 '
                     'if data block 33 201 34 Items[{id:"minecraft:diamond",count:20}] '
                     'run tellraw SmokeBo "SMOKE_NO_REPLAY"')
                if client.wait(timeout=25):
                    raise RuntimeError("Interrupted trade was not held for review")
            send("save-all flush")
        if trade != intent(work, buyer, seller):
            raise RuntimeError("Interrupted trade identity changed")
        check_crash(sql, stage, trade, buyer, seller)
        lines = (work / "console.log").read_text(encoding="utf8", errors="replace").splitlines()
        marker = f"Review interrupted trade {trade} for {buyer} in shop "
        expected = [line for line in lines if marker in line and f"Settlement = {stage}." in line]
        if len(expected) != 1:
            raise RuntimeError("Expected one review warning for the interrupted trade")
        # Elements logs the deliberate rejection as an error. Exempt only this shop
        # with the exact pending-delivery cause, never unrelated server errors.
        shop = json.loads((work / f"config/treasury/pending-deliveries/{trade}.json").read_text())["shop"]
        refused = [line for line in lines if line.endswith(f"Shop trade could not complete for {shop}")]
        if len(refused) != 1 or not any(f"Pending delivery needs review for {shop} or {buyer}" in line for line in lines):
            raise RuntimeError("Retry was not rejected by the pending-delivery hold")
        verify_console("\n".join(line for line in lines if line not in (expected[0], refused[0])), False)
        print(f"{stage} crash verified: correct ledger, no replay, hold retained", flush=True)


def seed_app_requests(sql, ada):
    """Keep the release flag closed. Only Ada has the Explorer preview role."""
    sql(f"""
        SET @ada=uuid_to_bin('{ada}');
        SET @account=(SELECT account_id FROM accounts WHERE account_type='PERSONAL' AND owner_uuid_bin=@ada);
        INSERT INTO explorer_role(player_uuid_bin, role) VALUES (@ada, 'admin');
        INSERT INTO explorer_identity(keycloak_sub, player_uuid_bin) VALUES ('smoke-ada', @ada);
        INSERT INTO developer_app(public_id, responsible_uuid_bin) VALUES (UUID(), @ada);
        SET @app=LAST_INSERT_ID();
        INSERT INTO developer_app_version(app_id, state, name, description, permissions, permission_reason,
            support_contact, discord_handle, backup_contact, hosting_provider)
            VALUES (@app,'APPROVED','Smoke Bot','test','payments.create','test','s','h','b','p');
        SET @version=LAST_INSERT_ID();
        UPDATE developer_app SET live_version_id=@version WHERE app_id=@app;
        INSERT INTO developer_app_grant(public_id, app_id, account_id, approver_uuid_bin, permissions,
            payment_limit, daily_limit, status, customer_ref) VALUES
            ('00000000-0000-4000-8000-000000000001',@app,@account,@ada,'payments.create',100,2500,'PENDING','one'),
            ('00000000-0000-4000-8000-000000000002',@app,@account,@ada,'payments.create',100,2500,'PENDING','two');
    """)


def verify_permissions(root, env, running_server, rest_api, sql, player_port, db_port, password, players):
    """Exercise actual LuckPerms membership changes and REST access on a separate world copy."""
    ada, bo = (player["uuid"] for player in players[:2])
    seed_app_requests(sql, ada)
    gov = sql("SELECT account_id FROM accounts WHERE display_name='GovSecurity'")
    other = sql("SELECT account_id FROM accounts WHERE display_name='MapleWorks Corporate Account'")
    sql("UPDATE feature_flags SET enabled=1 WHERE name IN "
        "('treasury.government_api_keys','treasury.government_key_access_check');"
        "INSERT INTO explorer_group(name,luckperms_node) VALUES ('SmokeStaff','group.smokestaff');")
    with snapshot(root) as work:
        url = "https://cdn.modrinth.com/data/Vebnzrzj/versions/dKAPoPGd/LuckPerms-NeoForge-5.4.150.jar"
        with urlopen(url, timeout=60) as response:
            data = response.read()
        if sha256(data).hexdigest() != "f161a939c7320e8a30569c37aae2c0f5bbb3cfbd77bebb233bd0f0787a2d0ef9":
            raise ValueError("Unexpected LuckPerms checksum")
        (work / "mods/luckperms.jar").write_bytes(data)
        cfg = work / "config/treasuryapi/config.yml"
        cfg.write_text(cfg.read_text(encoding="utf8").replace("interval-seconds: 1800", "interval-seconds: 2"),
                       encoding="utf8")
        with running_server(work) as (_, send, wait), rest_api(work, db_port, password) as api:
            wait("Group reconciliation cron scheduled", 10)
            send("lp creategroup smokestaff")
            wait("smokestaff was successfully created", 15)
            send("gov account member addgroup GovSecurity smokestaff")
            wait("Added group smokestaff", 15)
            driver = HERE / "headless/players.mjs"
            with sp.Popen(["node", str(driver), str(player_port), "government"], cwd=work,
                          env=dict(env, REST_PORT=api, GOV_ACCOUNT=gov, OTHER_ACCOUNT=other)) as client:
                try:
                    # REST treats an entirely empty group table as a stale sync and fails open.
                    # Keep a second real member so removing Ada tests a known-fresh snapshot.
                    wait("<SmokeBo> SMOKE_WITNESS", 45, client)
                    send("lp user SmokeBo parent add smokestaff")
                    wait("smokebo now inherits permissions from smokestaff", 10, client)
                    send('tellraw SmokeBo "SMOKE_WITNESS_OK"')
                    wait("<SmokeAda> SMOKE_PERMISSION", 30, client)
                    send("lp user SmokeAda permission set treasuryapi.government.issue true")
                    wait("treasuryapi.government.issue", 10, client)
                    send('tellraw SmokeAda "SMOKE_GRANTED"')
                    for action, marker, expected in (("add", "JOIN", "1"), ("remove", "LEAVE", "0")):
                        wait("<SmokeAda> SMOKE_" + marker, 25, client)
                        send("lp user SmokeAda parent " + action + " smokestaff")
                        for _ in range(24):
                            membership = sql(f"""
                                SELECT COUNT(*) FROM explorer_lp_group_member WHERE lp_group='smokestaff'
                                  AND player_uuid_bin=uuid_to_bin('{ada}');
                                SELECT COUNT(*) FROM explorer_lp_group_member WHERE lp_group='smokestaff'
                                  AND player_uuid_bin=uuid_to_bin('{bo}');
                                SELECT COUNT(*) FROM explorer_group_member JOIN explorer_group USING(group_id)
                                  WHERE name='SmokeStaff' AND source='luckperms' AND player_uuid_bin=uuid_to_bin('{ada}');
                            """)
                            if membership.splitlines() == [expected, "1", expected]:
                                break
                            time.sleep(.35)
                        else:
                            raise RuntimeError("LuckPerms did not reconcile " + action)
                        send(f'tellraw SmokeAda "SMOKE_{marker}_OK"')
                    if client.wait(timeout=60):
                        raise RuntimeError("Government driver failed")
                except Exception:
                    for line in (work / "console.log").read_text(encoding="utf8", errors="replace").splitlines():
                        if re.search(r"^\S+(?:Exception|Error):|smokestaff|/ERROR", line):
                            print(re.sub(r"[\w-]{12,}\.[\w-]+\.[\w-]+", "[redacted]", line.replace(password, "***"))[:200])
                    raise
                finally:
                    if client.poll() is None:
                        client.kill()
    if sql("SELECT revoked AND token IS NULL FROM api_keys WHERE key_type='GOVERNMENT'") != "1":
        raise RuntimeError("Expected exactly one revoked government credential")
    states = sql("SELECT status FROM developer_app_grant ORDER BY public_id; "
                 "SELECT event_type FROM developer_app_event ORDER BY event_type;")
    if states.splitlines() != ["DECLINED", "ACTIVE", "grant.approved", "grant.declined"]:
        raise RuntimeError("Unexpected app grant states or duplicate decision events")
