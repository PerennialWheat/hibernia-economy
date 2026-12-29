"""Read-only MariaDB / default JSON Elements audit. Run on a stopped server or matched backups."""
import argparse
from collections import Counter
from decimal import Decimal
import hashlib
import json
from pathlib import Path
import subprocess
import sys

SQL = """
START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY;
SELECT 'ledger',COUNT(*),SUM(amount),COUNT(DISTINCT txn_id) FROM ledger_postings;
SELECT 'issue','unbalanced or incomplete transaction',t.txn_id FROM ledger_txns t
LEFT JOIN ledger_postings p USING(txn_id) GROUP BY t.txn_id
HAVING COUNT(p.posting_id)<2 OR SUM(p.amount)<>0;
SELECT 'issue','orphan posting',p.posting_id FROM ledger_postings p
LEFT JOIN ledger_txns t USING(txn_id) LEFT JOIN accounts a USING(account_id)
LEFT JOIN account_balances_mat m USING(account_id)
WHERE t.txn_id IS NULL OR a.account_id IS NULL OR m.account_id IS NULL;
SELECT 'issue','materialized balance',m.account_id,m.balance,COALESCE(SUM(p.amount),0)
FROM account_balances_mat m LEFT JOIN ledger_postings p USING(account_id)
GROUP BY m.account_id,m.balance HAVING m.balance<>COALESCE(SUM(p.amount),0);
SELECT 'issue','sale amount or linkage',s.sale_id FROM chestshop_sale s
LEFT JOIN ledger_postings p USING(txn_id)
GROUP BY s.sale_id,s.total_price,s.txn_id,s.shop_account_id,s.direction
HAVING IF(s.total_price=0,s.txn_id IS NOT NULL,
 COUNT(p.posting_id)<>2 OR MAX(p.amount)<>s.total_price OR MIN(p.amount)<>-s.total_price
 OR (s.shop_account_id IS NOT NULL AND
 SUM(IF(p.account_id=s.shop_account_id,p.amount,0))<>IF(s.direction='BUY',s.total_price,-s.total_price)));
SELECT 'issue','shop payment without exactly one sale',t.txn_id
FROM ledger_txns t LEFT JOIN chestshop_sale s USING(txn_id)
WHERE t.plugin_system='ChestShop' AND t.tax_kind IS NULL GROUP BY t.txn_id HAVING COUNT(s.sale_id)<>1;
SELECT 'tax', (SELECT COALESCE(SUM(tax_amount),0) FROM chestshop_sale),
 COALESCE(SUM(p.amount),0) FROM ledger_txns t JOIN ledger_postings p USING(txn_id)
 WHERE t.plugin_system='ChestShop' AND t.tax_kind IS NOT NULL AND p.amount>0;
SELECT 'system',COALESCE(t.plugin_system,'-'),SUM(p.amount) FROM ledger_postings p
 JOIN accounts a USING(account_id) JOIN ledger_txns t USING(txn_id)
 WHERE (a.system_plugin_key='ChestShop System' OR HEX(a.owner_uuid_bin)='C5B0FFFFFFFFFFFEFFFFFFFFFFFFFFFE') AND a.account_type='SYSTEM' GROUP BY t.plugin_system;
SELECT 'escrow',t.txn_id,HEX(t.client_dedup_key),p.amount FROM ledger_txns t
 JOIN ledger_postings p USING(txn_id) JOIN accounts a USING(account_id)
 WHERE t.plugin_system='Elements' AND (a.system_plugin_key='ChestShop System' OR HEX(a.owner_uuid_bin)='C5B0FFFFFFFFFFFEFFFFFFFFFFFFFFFE') AND a.account_type='SYSTEM'
 AND t.message LIKE 'Elements %AUCTION%';
""" + Path(__file__).with_name('check-shop-receipts.sql').read_text(encoding='utf8') + "\nROLLBACK;\n"


def check(root, rows):
    problems = []
    payments = {}
    for row in rows:
        kind, *fields = row.split('\t')
        if kind == 'escrow':
            txn, key, amount = fields
            payments[int(txn)] = (key.lower(), Decimal(amount) * 100)
        elif kind == 'issue' or (kind == 'tax' and Decimal(fields[0]) != Decimal(fields[1])):
            problems.append(row)
        else:
            print(row)

    store = root / 'store'
    if not store.is_dir() or not (store / 'meta.json').is_file():
        raise ValueError('Expected the default Elements JSON store including meta.json')

    def data(name):
        path = store / (name + '.json')
        if not path.exists():
            print('Absent collection, assumed empty:', name)
            return {}
        return json.loads(path.read_text(encoding='utf8'))

    currency = 'treasury:credits'
    bids = {k: (int(v['top_bid']), v['top_bidder']) for k, v in data('listings').items()
            if v['currency'] == currency and v['status'] == 'active' and int(v['top_bid'])}
    bid_total = sum(amount for amount, _ in bids.values())
    boxes = Counter({k: int(v['money'][currency]) for k, v in data('collect').items()
                     if currency in v.get('money', {})})
    tills = sum(int(v.get('till', {}).get(currency, 0)) for v in data('player_shops').values())
    print('Credits in cents: bids', bid_total, 'boxes', sum(boxes.values()), 'tills', tills)
    if any(amount < 0 for amount in boxes.values()) or any(amount < 0 for amount, _ in bids.values()):
        problems.append('Negative stored auction balance')
    if tills:
        problems.append('Review outstanding shop tills against historical funding')
    journal = root / 'auction-audit'
    pending = journal / 'pending.json'
    if pending.exists():
        problems.append('Pending auction: ' + pending.read_text(encoding='utf8'))
    receipts = journal / 'receipts.jsonl'
    seen = set()
    expected = Counter()
    held = {}
    retained = 0
    net = sum(value for _, value in payments.values())
    if receipts.exists():
        with receipts.open(encoding='utf8') as stream:
            for line in stream:
                r = json.loads(line)
                if r['currency'] != currency:
                    continue
                op = r['operation']
                if op in seen:
                    problems.append('Duplicate operation ' + op)
                seen.add(op)
                if 'failure' in r:
                    continue
                action = r['action']
                amount = r.get('amount', 0)
                delta = r.get('boxDelta', 0)
                if action in ('bid', 'buy', 'collect'):
                    key = hashlib.sha256(('elements:' + op).encode()).hexdigest()
                    if payments.pop(r['txn'], None) != (key, -amount if action == 'collect' else amount):
                        problems.append('Posting mismatch ' + op)
                if action == 'collect':
                    if delta != -amount or r['boxOwner'] != r['actor']:
                        problems.append('Collection mismatch ' + op)
                else:
                    listing = r['listing']
                    old = held.pop(listing, (0, None))
                    if old != (r['previousBid'], r.get('previousBidder')):
                        problems.append('Bid history mismatch ' + op)
                    if action in ('bid', 'remove'):
                        if delta != old[0] or r.get('boxOwner') != old[1]:
                            problems.append('Refund mismatch ' + op)
                        if action == 'bid':
                            held[listing] = (amount, r['actor'])
                    elif action in ('buy', 'finish'):
                        gross = amount if action == 'buy' else old[0]
                        if not 0 <= delta <= gross or r['boxOwner'] != r['seller']:
                            problems.append('Seller payout mismatch ' + op)
                        retained += gross - delta
                    else:
                        raise ValueError(action)
                if delta:
                    expected[r['boxOwner']] += delta
    for txn in payments:
        problems.append(f'Unmatched auction txn {txn}')
    if boxes != expected or bids != held:
        problems.append('Stored bids or collections differ from receipt history')
    gap = net - bid_total - sum(boxes.values()) - retained
    print('Auction cents: net posted', net, 'gross less seller credits', retained, 'unexplained', gap)
    if gap:
        problems.append('Auction escrow difference')
    for problem in problems:
        print('REVIEW', problem)
    return bool(problems)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('elements', type=Path, help='elements_economy directory')
    parser.add_argument('mysql', nargs='+', help='mysql executable and connection arguments after --')
    args = parser.parse_args()
    result = subprocess.run([*args.mysql, '--batch', '--skip-column-names'],
                            input=SQL, text=True, capture_output=True)
    if result.returncode or not result.stdout.startswith('ledger\t'):
        sys.exit(result.stderr or 'SQL audit failed')
    sys.exit(int(check(args.elements, result.stdout.splitlines())))
