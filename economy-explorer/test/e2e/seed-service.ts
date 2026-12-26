import mysql from 'mysql2/promise';
import { testDbOptions } from '../integration/db';
import { assertDisposableDb } from '../integration/disposableDb';

export default async function seedService() {
  assertDisposableDb();
  const { sub, jti, iat, exp } = JSON.parse(Buffer.from(process.env.E2E_SERVICE_CLAIMS!, 'base64url').toString());
  const db = await mysql.createConnection(testDbOptions());
  try {
    await db.query("SET time_zone = '+00:00'");
    await db.execute(`INSERT INTO api_keys (key_id, key_type, owner_uuid_bin, jwt_id, issued_at, expires_at, revoked)
      VALUES (918273, 'SERVICE', uuid_to_bin(?), ?, FROM_UNIXTIME(?), FROM_UNIXTIME(?), 0)`, [sub, jti, iat, exp]);
  } finally {
    await db.end();
  }
}
