// Run inside the Explorer dependency environment against the disposable server only.
import assert from 'node:assert/strict';
import { db } from '../../economy-explorer/lib/db';
import { listAccountHistory } from '../../economy-explorer/lib/sql/accountHistory';
import { parseTableState } from '../../economy-explorer/lib/tables/core';
import { accountTxnsTable } from '../../economy-explorer/lib/tables/accountTxns';

async function verify() {
  try {
    const expected: [number, number, number][] = JSON.parse(process.argv[2]);
    assert.equal(expected.length, 2);
    for (const [accountId, txnId, amount] of expected) {
      const rows = await listAccountHistory(
        { accountId, beforeTxnId: null, minTxnId: null, limit: 25, scan: 100 },
        parseTableState({}, accountTxnsTable),
      );
      const row = rows.find(item => Number(item.txn_id) === txnId);
      assert.ok(row?.message?.includes('Test11C'));
      assert.equal(Number(row.amount), amount);
    }
    console.log('Explorer history verified both sides of the in-game payment');
  } finally {
    await db.destroy();
  }
}

verify().catch(() => {
  console.error('Explorer history verification failed');
  process.exitCode = 1;
});
