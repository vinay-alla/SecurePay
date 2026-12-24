#!/usr/bin/env node
// Turns the test reports of one CI run into badge files for shields.io, so the README can never claim more than CI saw.
//
//   node scripts/badges.mjs <folder with the reports> <output folder>
//
// Reads (anywhere below the folder): JUnit XML files (backend and ML service), vitest.json and jacoco.csv.
// Writes tests.json and coverage.json (https://shields.io/badges/endpoint-badge). Fails if a report is missing.
import { mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const attribute = (tag, name) => Number(tag.match(new RegExp(`\\s${name}="(\\d+)"`))?.[1] ?? 0);

/** Counts from the <testsuite> elements of a JUnit file (Maven writes one per class, pytest one in all). */
export function junit(xml) {
  const total = { passed: 0, failed: 0, skipped: 0 };
  for (const [tag] of xml.matchAll(/<testsuite\s[^>]*>/g)) {
    const failed = attribute(tag, 'failures') + attribute(tag, 'errors');
    const skipped = attribute(tag, 'skipped');
    total.failed += failed;
    total.skipped += skipped;
    total.passed += attribute(tag, 'tests') - failed - skipped;
  }
  return total;
}

export function vitest(json) {
  const r = JSON.parse(json);
  return { passed: r.numPassedTests, failed: r.numFailedTests, skipped: r.numPendingTests + (r.numTodoTests ?? 0) };
}

/** Line coverage in percent from JaCoCo's CSV report. */
export function lineCoverage(csv) {
  const [head, ...rows] = csv.trim().split(/\r?\n/).map((line) => line.split(','));
  const sum = (name) => rows.reduce((total, row) => total + Number(row[head.indexOf(name)]), 0);
  const covered = sum('LINE_COVERED');
  return (100 * covered) / (covered + sum('LINE_MISSED'));
}

export function badges(files) {
  const text = (pattern) => files.filter((f) => pattern.test(f.name)).map((f) => f.text);
  const suites = { backend: text(/TEST-.*\.xml$/).map(junit), 'ml-service': text(/pytest\.xml$/).map(junit), frontend: text(/vitest\.json$/).map(vitest) };
  const coverage = text(/jacoco\.csv$/);
  for (const [name, found] of Object.entries(suites)) if (found.length === 0) throw new Error(`No test report from ${name}`);
  if (coverage.length !== 1) throw new Error(`Expected one jacoco.csv, found ${coverage.length}`);
  const sum = (key) => Object.values(suites).flat().reduce((total, s) => total + s[key], 0);
  const [passed, failed, skipped] = ['passed', 'failed', 'skipped'].map(sum);
  const percent = Math.floor(lineCoverage(coverage[0])); // rounded down: never more than measured
  return {
    'tests.json': {
      schemaVersion: 1, label: 'tests',
      message: `${passed} passed${failed ? `, ${failed} failed` : ''}${skipped ? `, ${skipped} skipped` : ''}`,
      color: failed ? 'red' : skipped ? 'yellow' : 'brightgreen',
    },
    'coverage.json': {
      schemaVersion: 1, label: 'backend coverage', message: `${percent}%`,
      color: percent >= 80 ? 'brightgreen' : percent >= 60 ? 'yellow' : 'red',
    },
  };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [from, to] = process.argv.slice(2);
  const files = readdirSync(from, { recursive: true, withFileTypes: true }).filter((e) => e.isFile())
    .filter((e) => /\.(xml|json|csv)$/.test(e.name))
    .map((e) => ({ name: e.name, text: readFileSync(join(e.parentPath, e.name), 'utf8') }));
  mkdirSync(to, { recursive: true });
  for (const [name, badge] of Object.entries(badges(files))) {
    writeFileSync(join(to, name), `${JSON.stringify(badge)}\n`);
    console.log(`${name}: ${badge.label} ${badge.message}`);
  }
}
