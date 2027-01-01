"""Disposable NeoForge server smoke test. Python 3.11+, Docker and Java 21."""
import argparse
import base64
from contextlib import contextmanager, nullcontext
from hashlib import md5, sha256
import json
import os
from pathlib import Path
import re
import runpy
import secrets
import shutil
import signal
import socket
import subprocess as sp
import tempfile
import time
from urllib.request import urlopen
from uuid import UUID

ROOT = Path(__file__).resolve().parents[2]
VERSION = "21.1.268"
LOADER = Path("libraries/net/neoforged/neoforge") / VERSION
LAUNCH_ARGS = LOADER / ("win_args.txt" if os.name == "nt" else "unix_args.txt")
INSTALLER_SHA = "6e9da1f350ab34b303ebdec2d446389bd176632d84b61f7ba52eb5a80086c8ff"
DATABASE = "economy_smoke"


def java_env():
    # Do not inherit JDBC overrides, deployment secrets or JVM agents from the host.
    keep = ("PATH", "HOME", "JAVA_HOME", "SYSTEMROOT", "WINDIR", "TEMP", "TMP", "TMPDIR",
            "USERPROFILE", "LOCALAPPDATA", "APPDATA", "LANG", "LC_ALL", "PATHEXT")
    return {k: v for k, v in os.environ.items() if k.upper() in keep}


def install(root, runtime):
    if runtime:
        if not (runtime / LAUNCH_ARGS).is_file():
            raise ValueError(f"Expected an installed NeoForge {VERSION} runtime")
        shutil.copytree(runtime / "libraries", root / "libraries")
        return
    name = f"neoforge-{VERSION}-installer.jar"
    url = f"https://maven.neoforged.net/releases/net/neoforged/neoforge/{VERSION}/{name}"
    with urlopen(url, timeout=60) as response:
        data = response.read()
    if sha256(data).hexdigest() != INSTALLER_SHA:
        raise ValueError("Unexpected NeoForge installer checksum")
    (root / name).write_bytes(data)
    installer = sp.run(["java", "-jar", name, "--installServer"], cwd=root, env=java_env(),
                       stdout=sp.PIPE, stderr=sp.STDOUT, timeout=600)
    if installer.returncode or not (root / LAUNCH_ARGS).is_file():
        print(installer.stdout[-1800:].decode("utf8", errors="replace"))
        raise RuntimeError("NeoForge installation failed")


@contextmanager
def scratch_db():
    name = "neoforge-smoke-" + secrets.token_hex(8)
    password = secrets.token_hex(24)
    env = dict(os.environ, MARIADB_PASSWORD=password, MARIADB_ROOT_PASSWORD=secrets.token_hex(24))
    sp.run(["docker", "run", "-d", "--rm", "--name", name, "-p", "127.0.0.1::3306",
            "-e", "MARIADB_PASSWORD", "-e", "MARIADB_ROOT_PASSWORD", "-e", "MARIADB_USER=smoke",
            "-e", "MARIADB_DATABASE=" + DATABASE, "mariadb:10.11"], env=env, check=True)
    try:
        def sql(query):
            result = sp.run(["docker", "exec", "-i", name, "sh", "-c",
                             'MYSQL_PWD="$MARIADB_PASSWORD" mariadb -usmoke -BN "$MARIADB_DATABASE"'],
                            text=True, input=query, capture_output=True, timeout=30)
            if result.returncode:
                raise RuntimeError(result.stderr[-500:])
            return result.stdout.strip()

        port = sp.check_output(["docker", "port", name, "3306/tcp"], text=True).strip()
        match = re.fullmatch(r"127\.0\.0\.1:(\d+)", port)
        if not match:
            raise RuntimeError("Expected one loopback database port")
        for _ in range(60):
            # The temporary initialization server only accepts socket connections.
            if sp.run(["docker", "exec", name, "sh", "-c",
                       'MYSQL_PWD="$MARIADB_PASSWORD" mariadb --protocol=tcp -h127.0.0.1 '
                       '-usmoke "$MARIADB_DATABASE" -e "SELECT 1"'],
                      stdout=sp.DEVNULL, stderr=sp.DEVNULL, timeout=10).returncode == 0:
                break
            time.sleep(1)
        else:
            raise TimeoutError("MariaDB startup")
        yield match[1], password, sql, name
    finally:
        sp.run(["docker", "rm", "-f", name], check=True, timeout=30)


def configure(template, port, password):
    values = dict(host="127.0.0.1", port=port, username="smoke", database=DATABASE, password=password)
    lines = template.splitlines()
    inside = False
    for i, line in enumerate(lines):
        if re.match(r"^\w", line):
            inside = line.startswith("database:")
        field = re.match(r"^  (\w+):", line)
        if inside and field and field[1] in values:
            lines[i] = f"  {field[1]}: {values.pop(field[1])}"
        if inside and line.startswith("  url:"):
            lines[i] = '  url: ""'
        if line.startswith("  jwt-secret:"):
            lines[i] = "  jwt-secret: base64:" + base64.b64encode(secrets.token_bytes(48)).decode()
    if values:
        raise ValueError(f"Template missing database fields: {list(values)}")
    return "\n".join(lines) + "\n"


# Same pinned CurseMaven artifacts used by the NeoForge Gradle build.
REGION_MODS = {
    "worldedit-225608/5830452": "5e7752c97876d87411e3760bcc573cc431f43c453722e6959fa7fe54db1b01ca",
    "worldguard-neoforge-1706897/8944941": "7e5eeba20f9753ac9f51ef4db4b827d6ceea33823fee2c66245de28e4bf75242",
}


def prepare(root, files, port, password):
    cache = Path(os.getenv("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1/curse.maven"
    (root / "mods").mkdir()
    for coordinate, digest in REGION_MODS.items():
        name = coordinate.replace("/", "-") + ".jar"
        jar = next((cache / coordinate).glob("*/" + name), None)
        if jar:
            data = jar.read_bytes()
        else:
            with urlopen(f"https://cursemaven.com/curse/maven/{coordinate}/{name}", timeout=60) as response:
                data = response.read()
        if sha256(data).hexdigest() != digest:
            raise ValueError(f"Unexpected checksum: {name}")
        (root / "mods" / name).write_bytes(data)
    for key, data in files.items():
        if key.startswith("mods/"):
            target = root / key
        elif key.startswith("templates/"):
            target = root / "config" / Path(key).relative_to("templates")
            data = configure(data.decode(), port, password).encode()
        else:
            continue
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
    (root / "eula.txt").write_text("eula=true\n", encoding="ascii")


PLAYERS = ("SmokeAda", "SmokeBo", "SmokeCy")


def identities(names=PLAYERS):
    # Minecraft's offline profile identifier (Java UUID.nameUUIDFromBytes).
    profiles = []
    for name in names:
        digest = md5(("OfflinePlayer:" + name).encode(), usedforsecurity=False).digest()
        profiles.append({"name": name, "uuid": str(UUID(bytes=digest, version=3))})
    return profiles


def configure_server(root, players):
    # Fresh temporary workspace only. Never change the source server's properties.
    port = 0
    settings = "online-mode=true\nmax-players=1\n"
    if players:
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        settings = "online-mode=false\nenforce-secure-profile=false\nmax-players=3\ndifficulty=peaceful\n"
        # Exercise linked storage on a vanilla inventory without a Create dependency.
        pack = root / "world/datapacks/smoke-stock"
        tag = pack / "data/elements_economy/tags/block/stock_vaults.json"
        tag.parent.mkdir(parents=True)
        (pack / "pack.mcmeta").write_text(json.dumps({
            "pack": {"pack_format": 48, "description": "Disposable linked stock fixture"}
        }), encoding="utf8")
        tag.write_text(json.dumps({"replace": False, "values": ["minecraft:chest"]}), encoding="utf8")
        (root / "whitelist.json").write_text(json.dumps(identities()), encoding="ascii")
    (root / "server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port={port}\nwhite-list=true\nenforce-whitelist=true\n"
        "enable-rcon=false\nenable-query=false\nview-distance=3\nsimulation-distance=3\n"
        "level-type=minecraft:normal\nlevel-seed=1102\nspawn-protection=0\n" + settings, encoding="ascii")
    return port


def check_firms_and_keys(sql):
    ada, bo, _ = [player["uuid"] for player in identities()]
    accounts = sql("""
        SELECT f.display_name, LOWER(bin_to_uuid(f.proprietor_uuid_bin)), a.display_name,
               a.account_id=f.default_account_id, COALESCE(b.balance, 0.00)
        FROM firm f JOIN firm_accounts fa USING(firm_id)
        JOIN accounts a ON a.account_id=fa.account_id
        LEFT JOIN account_balances_mat b ON b.account_id=a.account_id
        WHERE fa.removed_at IS NULL AND f.is_archived=0 AND a.is_archived=0 AND a.account_type='BUSINESS';
    """)
    if sorted(accounts.splitlines()) != sorted([
        f"MapleWorks\t{ada}\tMapleWorks Corporate Account\t1\t50.00",
        f"MapleWorks\t{ada}\tReserve\t0\t0.00",
        f"PineWorks\t{bo}\tPineWorks Corporate Account\t1\t0.00",
    ]):
        raise RuntimeError(f"Unexpected active firm accounts: {accounts}")
    staff = sql("""
        SELECT LOWER(bin_to_uuid(e.player_uuid_bin)), e.left_at IS NULL
        FROM firm_employee e JOIN firm f USING(firm_id) WHERE f.display_name='MapleWorks';
    """)
    # The proprietor is stored on firm. Only the hired player has an employment row.
    if staff != bo + "\t0":
        raise RuntimeError(f"Unexpected employment records: {staff}")

    # Never return credential material to the test runner.
    keys = sql("""
        SELECT k.key_type, LOWER(bin_to_uuid(k.owner_uuid_bin)), k.revoked, k.token IS NULL,
               IF(k.account_id IS NULL, '-', LOWER(bin_to_uuid(a.owner_uuid_bin))),
               IF(k.firm_id IS NULL, '-', f.display_name)
        FROM api_keys k LEFT JOIN accounts a ON a.account_id=k.account_id AND a.account_type='PERSONAL'
        LEFT JOIN firm f ON f.firm_id=k.firm_id;
    """)
    if sorted(keys.splitlines()) != [
        f"BUSINESS\t{ada}\t1\t1\t-\tMapleWorks",
        f"PERSONAL\t{ada}\t1\t1\t{ada}\t-",
    ]:
        raise RuntimeError(f"Unexpected key scope, owner, revocation or storage: {keys}")
    print("Firm accounts, employment history and revoked key scopes verified", flush=True)


def check_payments(sql):
    ada, bo, cy = [player["uuid"] for player in identities()]
    accounts = sql("""
        SELECT LOWER(bin_to_uuid(owner_uuid_bin)), balance
        FROM accounts LEFT JOIN account_balances_mat USING(account_id)
        WHERE account_type='PERSONAL' AND is_archived=0;
    """).splitlines()
    if sorted(accounts) != sorted([ada + "\t10057.66", bo + "\t9892.34", cy + "\t10000.00"]):
        raise RuntimeError(f"Unexpected personal balances: {accounts}")
    if sql("SELECT COUNT(*) FROM accounts WHERE display_name='SmokeForbidden';") != "0":
        raise RuntimeError("A non-operator created a government account")

    # Verify each transfer independently, even if extra transactions net to zero.
    rows = sql("""
        SELECT t.txn_id, p.posting_id, a.account_id, t.plugin_system, t.message,
               IF(a.account_type='PERSONAL', LOWER(bin_to_uuid(a.owner_uuid_bin)), a.display_name), p.amount
        FROM ledger_txns t JOIN ledger_postings p USING(txn_id) JOIN accounts a USING(account_id)
        ORDER BY t.txn_id, p.posting_id;
    """)
    transactions = {}
    for row in rows.splitlines():
        txn, _, _, system, message, account, amount = row.split("\t")
        transactions.setdefault((txn, system, message), []).append((account, amount))
    actual = sorted((system, message, sorted(entries)) for (_, system, message), entries in transactions.items())
    expected = [("Treasury-Core", "Initial player funds",
                 sorted([("starting-balances", "-10000.00"), (owner, "10000.00")])) for owner in (ada, bo, cy)]
    expected.append(("Treasury-Pay", "Payment from SmokeAda to SmokeBo: Test11C",
                     sorted([(ada, "-12.34"), (bo, "12.34")])))
    corporate = "MapleWorks Corporate Account"
    expected.extend([
        ("BusinessPlugin", "Business deposit: Invoice 42", sorted([(ada, "-75.00"), (corporate, "75.00")])),
        ("BusinessPlugin", "Business withdrawal", sorted([(ada, "25.00"), (corporate, "-25.00")])),
        ("ChestShop", f"SmokeBo bought x1 Diamond from {ada}", sorted([(bo, "-10.00"), (ada, "10.00")])),
        ("realty", "Rental Payment: testlease", sorted([(bo, "-5.00"), (ada, "5.00")])),
        ("realty", "Lease Extension Payment: testlease", sorted([(bo, "-5.00"), (ada, "5.00")])),
        ("realty", "Plot Purchase: testplot", sorted([(bo, "-100.00"), (ada, "100.00")])),
    ])
    if actual != sorted(expected) or sql("SELECT COUNT(*) FROM ledger_txns;") != str(len(expected)):
        raise RuntimeError(f"Unexpected transaction set or ledger entries: {actual}")
    print("Ledger verified: ten transactions, twenty postings", flush=True)
    return rows


def verify_console(text, first):
    required = ["Treasury enabled (NeoForge port ", "Business enabled (NeoForge port ",
                "TreasuryAPI enabled (NeoForge port ", "Realty backend ready (database ",
                "Treasury economy connected", "Starting Minecraft server on 127.0.0.1:",
                "Primary currency:", "(treasury:credits)", "Shop sale handler added by another mod: treasury:chestshop_ledger",
                "Economy provider: Elements: Economy", "HIBERNIA_SMOKE_READY", "Stopping server",
                "All dimensions are saved", "Storage saved and closed."]
    missing = [marker for marker in required if marker not in text]
    if missing:
        raise RuntimeError(f"Missing server evidence: {missing}")
    for line in text.splitlines():
        if first and re.fullmatch(r"SEVERE: default-(freehold-authority|leasehold-landlord) could not be resolved: "
                                  r"'GovSecurity' \(party\.unknown-account\); type: government", line):
            continue
        if re.search(r"/(ERROR|FATAL)\]|^SEVERE:|NoClassDefFoundError|Exception in thread", line):
            raise RuntimeError("Unexpected server error: " + line[:300])


def check_receipt_guard(sql):
    """Same total tax, wrong amounts on two trades. The third trade is valid."""
    query = (ROOT / "ops/check-shop-receipts.sql").read_text(encoding="utf8")
    rows = sql("""
        WITH chestshop_sale AS (
            SELECT n sale_id, n txn_id, 10 total_price, n tax_amount,
                   UNHEX(LPAD(HEX(n),32,'0')) elements_trade_id
            FROM (SELECT 1 n UNION ALL SELECT 2 UNION ALL SELECT 3) cases_
        ), ledger_txns AS (
            SELECT txn_id, 'ChestShop' plugin_system, NULL tax_kind,
                   UNHEX(SHA2(CONCAT('chestshop:settle:', LOWER(bin_to_uuid(elements_trade_id))),256)) client_dedup_key
            FROM chestshop_sale
            UNION ALL
            SELECT txn_id+10, 'ChestShop', 'sales',
                   UNHEX(SHA2(CONCAT('chestshop:tax:', LOWER(bin_to_uuid(elements_trade_id))),256))
            FROM chestshop_sale
        ), ledger_postings AS (
            SELECT txn_id, 7 account_id, 10 amount FROM chestshop_sale
            UNION ALL SELECT 11,7,-2 UNION ALL SELECT 12,7,-1 UNION ALL SELECT 13,7,-3
        )
    """ + query)
    if sorted(rows.splitlines()) != [f"issue\tshop settlement evidence\t{i}" for i in (1, 2)]:
        raise RuntimeError(f"Shop audit failed to isolate swapped taxes: {rows}")


def check_market(sql):
    ada, bo, _ = [player["uuid"] for player in identities()]
    # Use the persisted position, owner and ledger reference, not an assumed account ID.
    shop = sql("""
        SELECT LOWER(bin_to_uuid(shop_owner_uuid_bin)), material, buy_price, current_stock,
               active, sign_x, sign_y, sign_z
        FROM chestshop_shop;
    """)
    if shop != f"{ada}\tDIAMOND\t10.00\t20\t1\t33\t201\t34":
        raise RuntimeError(f"Unexpected Elements registry: {shop}")
    sale = sql("""
        SELECT LOWER(bin_to_uuid(s.shop_owner_uuid_bin)), LOWER(bin_to_uuid(s.customer_uuid_bin)),
               s.direction, s.material, s.quantity, s.total_price, s.tax_amount, s.shop_stock,
               s.elements_trade_id IS NOT NULL, t.plugin_system, s.sign_x, s.sign_y, s.sign_z
        FROM chestshop_sale s LEFT JOIN ledger_txns t USING(txn_id);
    """)
    if sale != f"{ada}\t{bo}\tBUY\tDIAMOND\t1\t10.00\t0.00\t15\t1\tChestShop\t33\t201\t34":
        raise RuntimeError(f"Unexpected Elements sale or ledger link: {sale}")
    issues = sql((ROOT / "ops/check-shop-receipts.sql").read_text(encoding="utf8"))
    if issues:
        raise RuntimeError(f"Invalid shop settlement evidence: {issues}")
    title = sql("""
        SELECT r.worldGuardRegionId, LOWER(p.playerUuid), a.display_name, f.price IS NULL,
               h.eventType, h.price, h.buyerPartyId=f.titleHolderPartyId, h.authorityPartyId=f.authorityPartyId
        FROM RealtyRegion r JOIN FreeholdContract f USING(realtyRegionId)
        LEFT JOIN PersonalParty p ON p.partyId=f.titleHolderPartyId
        LEFT JOIN AccountParty ap ON ap.partyId=f.authorityPartyId
        LEFT JOIN accounts a ON a.account_id=ap.accountId AND a.account_type='GOVERNMENT'
        LEFT JOIN FreeholdHistory h ON h.worldId=r.worldId AND h.worldGuardRegionId=r.worldGuardRegionId;
    """)
    if title != f"testplot\t{bo}\tGovSecurity\t1\tBUY\t100\t1\t1":
        raise RuntimeError(f"Unexpected Realty title or purchase history: {title}")
    print("Registry stock, sale, ledger link, title and purchase history verified", flush=True)


def check_lease(sql):
    ada, bo, _ = identities()
    lease = sql("""
        SELECT r.worldGuardRegionId, LOWER(p.playerUuid), LOWER(l.tenantId), l.price,
               l.currentMaxExtensions, l.maxExtensions, TIMESTAMPDIFF(SECOND, l.startDate, l.endDate),
               h.eventType, h.price, h.tenantId=l.tenantId, h.landlordPartyId=l.landlordPartyId
        FROM LeaseholdContract l JOIN RealtyRegion r USING(realtyRegionId)
        LEFT JOIN PersonalParty p ON p.partyId=l.landlordPartyId
        LEFT JOIN LeaseholdHistory h ON h.worldId=r.worldId AND h.worldGuardRegionId=r.worldGuardRegionId
        ORDER BY h.historyId;
    """)
    expected = [f"testlease\t{ada['uuid']}\t{bo['uuid']}\t5\t1\t2\t172800\t{event}\t5\t1\t1"
                for event in ("RENT", "RENEW")]
    if lease.splitlines() != expected:
        raise RuntimeError(f"Unexpected tenant, renewal or lease history: {lease}")
    print("Lease tenant, term, renewal and history verified", flush=True)


def interrupt_purchase(container, sql, send, wait, client):
    """Block only SmokeCy's debit in the disposable DB until the client disconnects."""
    cy = identities()[2]["uuid"]
    account = sql("SELECT account_id FROM accounts WHERE account_type='PERSONAL' "
                  f"AND owner_uuid_bin=uuid_to_bin('{cy}');")
    if not account.isdecimal():
        raise RuntimeError("Expected exactly one rival account")
    command = ["docker", "exec", "-i", container, "sh", "-c",
               'MYSQL_PWD="$MARIADB_PASSWORD" mariadb -usmoke -BN "$MARIADB_DATABASE"']
    with sp.Popen(command, stdin=sp.PIPE, stdout=sp.DEVNULL, text=True) as lock:
        try:
            lock.stdin.write(f"BEGIN;\nSELECT balance FROM account_balances_mat WHERE account_id={account} "
                             "FOR UPDATE;\nSELECT GET_LOCK('smoke.holder', 0);\n")
            lock.stdin.flush()
            for _ in range(20):
                if sql("SELECT IS_USED_LOCK('smoke.holder') IS NOT NULL;") == "1":
                    break
                time.sleep(.1)
            else:
                raise TimeoutError("Cannot hold rival balance")
            send('tellraw SmokeAda "SMOKE_LOCK_READY"')
            # PROCESS is needed only to observe InnoDB waits inside the throwaway container.
            for _ in range(30):
                blocked = sp.check_output(
                    ["docker", "exec", "-i", container, "sh", "-c",
                     'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" mariadb -uroot -BN'],
                    text=True, timeout=5, input="""
                    SELECT COUNT(*) FROM information_schema.innodb_lock_waits w
                    JOIN information_schema.innodb_trx t ON t.trx_id=w.blocking_trx_id
                    WHERE t.trx_mysql_thread_id=IS_USED_LOCK('smoke.holder');
                """).strip()
                if blocked == "1":
                    break
                time.sleep(.1)
            else:
                raise TimeoutError("Rival debit never waited on the balance lock")
            # Keep the debit waiting while vanilla automation interacts with the actual
            # linked inventories. Insertion is allowed, extraction is protected.
            send("setblock 33 200 34 hopper")
            send("setblock 35 200 34 hopper")
            send("setblock 35 202 34 hopper")
            send("item replace block 35 202 34 container.0 with minecraft:diamond 5")
            wait("[Server] SMOKE_AUTOMATION_OK", 10, client, probe=(
                'execute if data block 35 201 34 Items[{id:"minecraft:diamond",count:5}] '
                'if data block 33 201 34 Items[{id:"minecraft:diamond",count:16}] '
                'unless data block 35 202 34 Items[0] unless data block 35 200 34 Items[0] '
                'unless data block 33 200 34 Items[0] run say SMOKE_AUTOMATION_OK'))
            send('tellraw SmokeAda "SMOKE_BLOCKED"')
            wait("<SmokeAda> SMOKE_RELEASE", 15, client)
            wait("SmokeCy left the game", 10, client)
        finally:
            # EOF rolls back the uncommitted session, including on a failed assertion.
            try:
                lock.communicate(timeout=5)
            except sp.TimeoutExpired:
                lock.kill()
                raise
    if lock.returncode:
        raise RuntimeError("Failed to release rival balance")
    if sql(f"BEGIN; SELECT balance FROM account_balances_mat WHERE account_id={account} FOR UPDATE; "
           "SELECT COUNT(*) FROM chestshop_sale; ROLLBACK;") != "10000.00\n0":
        raise RuntimeError("Interrupted shop debit or receipt survived rollback")
    send('tellraw SmokeAda "SMOKE_ROLLBACK_OK"')


def signing_secret(root):
    config = (root / "config/treasuryapi/config.yml").read_text(encoding="utf8")
    secret = re.search(r"^  jwt-secret: (base64:\S+)", config, re.M)
    if not secret:
        raise RuntimeError("Missing generated TreasuryAPI secret")
    return secret[1]


@contextmanager
def rest_api(root, db_port, password, hook_port=None):
    """Use the actual server key and migrated disposable schema. Never publish the log."""
    jars = [p for p in (ROOT / "treasury-rest-api/build/libs").glob("*.jar")
            if not p.name.endswith(("-plain.jar", "-sources.jar", "-javadoc.jar"))]
    if len(jars) != 1:
        raise RuntimeError("Expected one REST application jar. Run :treasury-rest-api:clean :treasury-rest-api:bootJar")
    jar = jars[0]
    env = dict(java_env(), SERVER_ADDRESS="127.0.0.1", SERVER_PORT="0",
               DB_URL=f"jdbc:mariadb://127.0.0.1:{db_port}/{DATABASE}", DB_USERNAME="smoke",
               DB_PASSWORD=password, JWT_SECRET=signing_secret(root), WEBHOOK_ENABLED="false")
    args = ["java", "-Xmx384m", "-jar", str(jar), "--treasury.activity.flush-ms=1000"]
    if hook_port:
        env.update(WEBHOOK_ENABLED="true", WEBHOOK_POLL_MS="250", WEBHOOK_RETRY_BASE_SECONDS="2")
        args.append(f"--treasury.webhook.insecure-test-targets=127.0.0.1:{hook_port}")
    log = root / "rest.log"
    with log.open("wb") as out, sp.Popen(args, cwd=root, env=env, stdout=out, stderr=sp.STDOUT) as proc:
        try:
            for _ in range(180):
                output = log.read_text(encoding="utf8", errors="replace")
                bound = re.search(r"Tomcat started on port (\d+)", output)
                if proc.poll() is not None:
                    raise RuntimeError("REST startup failed")
                if bound:
                    yield bound[1]
                    return
                time.sleep(.5)
            raise TimeoutError("REST startup")
        finally:
            if proc.poll() is None:
                proc.terminate()
                try:
                    proc.wait(timeout=15)
                except sp.TimeoutExpired:
                    proc.kill()


def run_players(root, port, first, send, wait, sql, container, rest_port):
    phase = "fresh" if first else "restart"
    if first:
        send("forceload add 32 32")
        send("gamerule spawnRadius 0")
        send("setworldspawn 33 201 32")
        # Only seed once. A missing barrel after restart must fail the test.
        # Chunk tickets are asynchronous. Wait for the block position before filling.
        wait("[Server] SMOKE_CHUNK_READY", 15,
             probe="execute if loaded 33 201 34 run say SMOKE_CHUNK_READY")
        send("fill 32 200 32 37 200 37 stone")
        send("setblock 35 201 34 chest")
        send("setblock 33 201 34 barrel")
        send("item replace block 33 201 34 container.0 with minecraft:diamond 16")
        wait("Replaced a slot at 33, 201, 34", 15)

    driver = ROOT / "ops/integration/headless/players.mjs"
    with sp.Popen(["node", str(driver), str(port), phase], cwd=root,
                  env=dict(java_env(), REST_PORT=rest_port or "")) as client:
        try:
            if first:
                wait("<SmokeAda> SMOKE_SELECTION", 135, client)
                send("op SmokeAda")
                send('tellraw SmokeAda "SMOKE_SELECT_READY"')
            wait("<SmokeAda> SMOKE_MARKET", 30, client)
            if first:
                send("deop SmokeAda")
                wait("Made SmokeAda no longer a server operator", 10, client)
            send("tp SmokeAda 33.5 201 32.5 0 30")
            send("tp SmokeBo 34.5 201 32.5 26.565 28")
            send('tellraw SmokeAda "SMOKE_MARKET_READY"')
            send("tp SmokeCy 32.5 201 32.5 -26.565 28")
            if first:
                wait("<SmokeAda> SMOKE_VAULT", 20, client)
                # The owner saw both spawn packets. Neither display belongs to the world.
                send("execute unless entity @e[tag=elements_economy_shop_display] run say SMOKE_PACKET_DISPLAYS")
                wait("[Server] SMOKE_PACKET_DISPLAYS", 5, client)
                send("tp SmokeAda 33.5 201 32.5 -45 22")
                send('tellraw SmokeAda "SMOKE_VAULT_READY"')
                wait("<SmokeAda> SMOKE_BARREL", 20, client)
                send("tp SmokeAda 33.5 201 32.5 0 30")
                send('tellraw SmokeAda "SMOKE_BARREL_READY"')
                wait("<SmokeAda> SMOKE_LOCK", 25, client)
                interrupt_purchase(container, sql, send, wait, client)
            wait("<SmokeBo> SMOKE_STOCK", 45, client)
            # clear with a maximum of zero only counts. Reset scores on both boots.
            if not first:
                send("execute store result score rival smoke run clear SmokeCy diamond 0")
                send("execute if score rival smoke matches 0 run say SMOKE_RIVAL_EMPTY")
                wait("[Server] SMOKE_RIVAL_EMPTY", 10, client)
            send("execute store result score owned smoke run clear SmokeBo diamond 0")
            send("execute store result score stacks smoke run data get block 33 201 34 Items")
            send('execute if score owned smoke matches 1 if score stacks smoke matches 1 '
                 'if data block 33 201 34 Items[{id:"minecraft:diamond",count:20}] '
                 'if block 35 201 34 chest unless data block 35 201 34 Items[0] '
                 'if block 35 200 34 hopper unless data block 35 200 34 Items[0] '
                 'if block 33 200 34 hopper unless data block 33 200 34 Items[0] '
                 'run tellraw SmokeBo "SMOKE_INVENTORY_OK"')
            if client.wait(timeout=30):
                raise RuntimeError("Headless player checks failed")
        finally:
            if client.poll() is None:
                client.kill()


@contextmanager
def running_server(root, options=()):
    log = root / "console.log"

    def console():
        return log.read_text(encoding="utf8", errors="replace")

    with log.open("wb") as output, sp.Popen(
        ["java", *options, "-Xms512M", "-Xmx3G", "@" + LAUNCH_ARGS.as_posix(), "--nogui"],
        cwd=root, env=java_env(), stdin=sp.PIPE, stdout=output, stderr=sp.STDOUT
    ) as server:
        def send(command):
            server.stdin.write((command + "\n").encode())
            server.stdin.flush()

        def wait(marker, timeout, client=None, probe=None):
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                if client is not None and client.poll() is not None:
                    raise RuntimeError(f"Headless players exited before {marker}")
                if server.poll() is not None:
                    raise RuntimeError(f"Server exited {server.returncode} before {marker}")
                if marker in console():
                    return
                if probe:
                    send(probe)
                time.sleep(.5)
            raise TimeoutError(marker)

        try:
            wait(")! For help,", 240)
            yield server, send, wait
            if server.poll() is not None:
                return
            send("stop")
            if server.wait(timeout=90):
                raise RuntimeError("Unclean server shutdown")
        finally:
            if server.poll() is None:
                try:
                    send("stop")
                    server.wait(timeout=30)
                except (OSError, sp.TimeoutExpired):
                    server.kill()
                    server.wait()


def boot(root, sql, first, player_port, container, db_port, password):
    postings = None
    with running_server(root) as (_, send, wait):
        def console():
            return (root / "console.log").read_text(encoding="utf8", errors="replace")

        # A second clean world would otherwise pass all database checks.
        if first:
            send("scoreboard objectives add smoke dummy")
            send("scoreboard players set fixture smoke 11")
        send("execute if score fixture smoke matches 11 run say HIBERNIA_SMOKE_READY")
        wait("[Server] HIBERNIA_SMOKE_READY", 30)
        history = sql("SELECT version FROM flyway_schema_history WHERE version IS NOT NULL AND success=1;")
        expected = {p.name.split("__")[0][1:] for p in
                    (ROOT / "economy-flyway/src/main/resources/db/migration").glob("V*__*.sql")}
        if (not expected or set(history.splitlines()) != expected
                or sql("SELECT COUNT(*) FROM flyway_schema_history WHERE success=0;") != "0"):
            raise RuntimeError("Installed Flyway versions differ from the checked-out migrations")
        count = len(expected) if first else 0
        if f"Economy schema ready: {count} migration(s) applied." not in console():
            raise RuntimeError("Unexpected number of applied migrations")
        if first:
            send("gov account create GovSecurity")
        for _ in range(30):
            if sql("SELECT COUNT(*) FROM accounts WHERE account_type='GOVERNMENT' "
                   "AND display_name='GovSecurity' AND is_archived=0;") == "1":
                break
            time.sleep(.5)
        else:
            raise RuntimeError("Missing GovSecurity fixture")
        print(f"Verified {len(expected)} migrations and GovSecurity", flush=True)
        sql("SELECT COUNT(*) FROM Party; SELECT COUNT(*) FROM elements_server_shop_account;")
        if player_port:
            wait(f"Starting Minecraft server on 127.0.0.1:{player_port}", 5)
            with rest_api(root, db_port, password) if first else nullcontext() as rest_port:
                run_players(root, player_port, first, send, wait, sql, container, rest_port)
            for name in PLAYERS:
                wait(f"{name} left the game", 15)
            postings = check_payments(sql)
            check_firms_and_keys(sql)
            check_receipt_guard(sql)
            check_market(sql)
            check_lease(sql)
        if not sql((ROOT / "ops/money-invariants.sql").read_text(encoding="utf8")).startswith("OK\t"):
            raise RuntimeError("Money invariants failed")
        send("save-all flush")
    verify_console(console(), first)
    return postings


def explorer_history(sql, port, password):
    rows = sql("""SELECT p.account_id, t.txn_id, p.amount FROM ledger_txns t
                  JOIN ledger_postings p USING(txn_id) WHERE t.message LIKE '%Test11C' ORDER BY p.amount""")
    expected = [[int(account), int(txn), float(amount)] for account, txn, amount in
                (line.split("\t") for line in rows.splitlines())]
    if ([row[2] for row in expected] != [-12.34, 12.34] or expected[0][0] == expected[1][0]
            or expected[0][1] != expected[1][1]):
        raise RuntimeError("Expected both sides of the in-game payment")
    sp.run(["node", "--conditions=react-server", "--import", "tsx", "../ops/integration/explorer-history.ts",
            json.dumps(expected)], cwd=ROOT / "economy-explorer", check=True, timeout=45,
           # Resolve Next's bundled server-only marker exactly as a server component does.
           env=dict(java_env(), NODE_PATH=str(ROOT / "economy-explorer/node_modules/next/dist/compiled"),
                    DB_HOST="127.0.0.1", DB_PORT=port, DB_USERNAME="smoke",
                    DB_PASSWORD=password, DB_NAME=DATABASE))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--runtime", type=Path, help="Copy only libraries from a local server installation")
    parser.add_argument("--build", action="store_true", help="Rebuild the pinned mods before local verification")
    parser.add_argument("--players", action="store_true", help="Exercise three loopback-only protocol players")
    parser.add_argument("--extended", action="store_true",
                        help="Also check Explorer history and apps, webhooks, Create, recovery and LuckPerms in disposable fixtures")
    args = parser.parse_args()
    if args.extended:
        args.players = True
        if not (ROOT / "economy-explorer/.next/BUILD_ID").is_file():
            parser.error("Build economy-explorer and install Playwright Chromium before --extended")
    if args.players and not (ROOT / "ops/integration/headless/node_modules/minecraft-protocol").is_dir():
        parser.error("Run npm ci --ignore-scripts in ops/integration/headless first")
    eula = args.runtime and args.runtime / "eula.txt"
    accepted = eula and eula.is_file() and "eula=true" in eula.read_text().splitlines()
    if not accepted and os.getenv("MINECRAFT_EULA") != "true":
        parser.error("Requires existing Minecraft EULA acceptance (https://aka.ms/MinecraftEULA)")
    if not re.search(r'version "21[."]', sp.check_output(
            ["java", "-version"], stderr=sp.STDOUT, text=True, env=java_env())):
        parser.error("Use Java 21")
    package = runpy.run_path(str(ROOT / "ops/package-release.py"))
    refs = package["revisions"]()
    if args.build:
        package["build"]()
        if args.players:
            wrapper = [str(ROOT / "gradlew.bat")] if os.name == "nt" else ["sh", "gradlew"]
            sp.run([*wrapper, ":treasury-rest-api:bootJar"], cwd=ROOT, check=True)
        if refs != package["revisions"]():
            raise RuntimeError("Checkout changed during the build")
    files = package["assemble"](refs)
    # Resolve Windows short names before ModLauncher builds its classpath.
    with tempfile.TemporaryDirectory(prefix="hibernia-smoke-", dir=Path(tempfile.gettempdir()).resolve()) as tmp:
        root = Path(tmp)
        install(root, args.runtime)
        with scratch_db() as (port, password, sql, container):
            prepare(root, files, port, password)
            player_port = configure_server(root, args.players)
            original = None
            for first in (True, False):
                try:
                    postings = boot(root, sql, first, player_port, container, port, password)
                    if first:
                        original = postings
                    elif postings != original:
                        raise RuntimeError("Account, transaction or posting identity changed on restart")
                except Exception:
                    log = root / "console.log"

                    if log.exists():
                        for line in log.read_text(encoding="utf8", errors="replace").splitlines()[-12:]:
                            safe = re.sub(r"[\w-]{12,}\.[\w-]+\.[\w-]+", "[redacted]", line.replace(password, "***"))
                            print("server:", safe[:240])
                    raise
                print("Clean boot passed" if first else "Restart passed", flush=True)
            if args.extended:
                extra = runpy.run_path(str(ROOT / "ops/integration/extended.py"))
                explorer_history(sql, port, password)
                extra["verify_create"](root, java_env(), running_server, verify_console, check_market, sql)
                # Both copies start at the same clean inventory snapshot. Only the last
                # scenario changes committed money in this disposable database.
                for stage in ("unpaid", "paid"):
                    extra["verify_crash"](root, java_env(), running_server, verify_console, sql,
                                          player_port, identities(), stage)
                extra["verify_permissions"](root, java_env(), running_server, rest_api, sql, player_port,
                                            port, password, identities())
                extra["verify_browser"](root, java_env(), running_server, rest_api, sql, player_port,
                                        port, password, identities, signing_secret(root))
                if not sql((ROOT / "ops/money-invariants.sql").read_text(encoding="utf8")).startswith("OK\t"):
                    raise RuntimeError("Money invariants failed after crash recovery")


if __name__ == "__main__":
    def interrupt(signum, frame):
        raise KeyboardInterrupt
    signal.signal(signal.SIGTERM, interrupt)
    main()
