import { execFileSync } from 'node:child_process';
import config from './playwright.config';
import { assertDisposableDb } from './test/integration/disposableDb';

// Dedicated local run. Workers inherit the test URL and must not mint another key.
const server = config.webServer;
if (server && !Array.isArray(server)) {
  assertDisposableDb();
  const api = new URL(process.env.TREASURY_API_BASE_URL ?? '');
  if (api.protocol !== 'http:' || api.hostname !== '127.0.0.1' || api.origin !== process.env.TREASURY_API_BASE_URL) {
    throw new Error('Use the loopback origin of a disposable REST server, without a path.');
  }
  const secret = process.env.E2E_REST_JWT_SECRET;
  if (!secret || process.env.TREASURY_ADMIN_TOKEN) {
    throw new Error('Set E2E_REST_JWT_SECRET to the disposable REST secret and unset TREASURY_ADMIN_TOKEN.');
  }
  delete process.env.E2E_REST_JWT_SECRET;
  const token = execFileSync(process.execPath, [
    'scripts/mint-service-token.mjs', '--owner', '00000000-0000-0000-0000-000000000abc',
    '--key-id', '918273', '--days', '1',
  ], { encoding: 'utf8', env: { ...process.env, JWT_SECRET: secret } }).trim();
  // Seed only the metadata of the token we just generated, after the normal schema reset.
  process.env.E2E_SERVICE_CLAIMS = token.split('.')[1];
  process.env.ADMIN_STACK_REST_E2E = '1';
  delete process.env.E2E_AUTH_SHIM;
  server.env = { ...server.env, E2E_TEST_AUTH: '0', TREASURY_ADMIN_TOKEN: token };
  config.globalSetup = ['./test/e2e/global-setup.ts', './test/e2e/seed-service.ts'];
} else if (process.env.TEST_WORKER_INDEX === undefined) {
  throw new Error('Unset E2E_BASE_URL. This suite requires the managed test app.');
}

const restConfig = {
  ...config,
  workers: 1,
  grep: /operators complete recovery|an operator adds, retargets and removes/,
  projects: config.projects?.filter(p => p.name === 'chromium' || p.name === 'mobile')
    .map(p => ({ ...p, dependencies: [] })),
};

export default restConfig;
