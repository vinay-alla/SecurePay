import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

// The local stack has published demo passwords, so it must not be reachable from the rest of the network. On Windows
// a port published on every address also goes through WSL's relay, which loses parallel connections.
test('docker compose publishes every port on this computer only', () => {
  const compose = readFileSync(new URL('../docker-compose.yml', import.meta.url), 'utf8');
  const ports = [...compose.matchAll(/^\s+- "((?:[\d.]+:)?\d+:\d+)"/gm)].map((m) => m[1]);
  assert.ok(ports.length >= 4);
  assert.deepEqual(ports.filter((p) => !p.startsWith('127.0.0.1:')), []);
});
