// Run with:  node --test scripts/badges.test.mjs
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { badges } from './badges.mjs';

const reports = [
  { name: 'TEST-a.xml', text: '<testsuite name="a" time="1" tests="5" errors="0" skipped="0" failures="0"><properties/></testsuite>' },
  { name: 'TEST-b.xml', text: '<testsuite tests="3" errors="0" skipped="0" failures="0">\n<testcase name="x"/></testsuite>' },
  { name: 'pytest.xml', text: '<testsuites name="all"><testsuite name="pytest" errors="0" failures="0" skipped="0" tests="4"></testsuite></testsuites>' },
  { name: 'vitest.json', text: '{"numPassedTests":10,"numFailedTests":0,"numPendingTests":0,"numTodoTests":0}' },
  { name: 'jacoco.csv', text: 'GROUP,LINE_MISSED,LINE_COVERED\nx,10,50\nx,5,35\n' },
];
const replace = (name, text) => reports.map((r) => (r.name === name ? { name, text } : r));

test('adds up every suite and rounds coverage down', () => {
  const b = badges(reports);
  assert.equal(b['tests.json'].message, '22 passed');
  assert.equal(b['tests.json'].color, 'brightgreen');
  assert.equal(b['coverage.json'].message, '85%');
  assert.equal(badges(replace('jacoco.csv', 'LINE_MISSED,LINE_COVERED\n101,899\n'))['coverage.json'].message, '89%');
});

test('failures and skipped tests show', () => {
  const b = badges(replace('TEST-b.xml', '<testsuite tests="3" errors="1" skipped="1" failures="0">'))['tests.json'];
  assert.equal(b.message, '20 passed, 1 failed, 1 skipped');
  assert.equal(b.color, 'red');
});

test('a missing report is an error, not a smaller number', () => {
  assert.throws(() => badges(reports.filter((r) => r.name !== 'vitest.json')), /frontend/);
  assert.throws(() => badges(reports.filter((r) => r.name !== 'jacoco.csv')), /jacoco/);
});

test('the README uses the generated badges and no typed-in numbers', () => {
  const readme = readFileSync(new URL('../README.md', import.meta.url), 'utf8');
  for (const name of ['tests.json', 'coverage.json']) assert.ok(readme.includes(`%2Fbadges%2F${name}`), name);
  assert.doesNotMatch(readme, /img\.shields\.io\/badge\/(tests|backend%20coverage)/);
});
