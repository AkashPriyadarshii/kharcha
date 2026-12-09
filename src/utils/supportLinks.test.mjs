import test from 'node:test';
import assert from 'node:assert/strict';
import { formatDiagnostics } from './diagnostics.ts';
import {
  buildIssueUrl,
  buildMailto,
  buildPrefilledBody,
  MAX_REPORT_URL_LENGTH,
} from './supportLinks.ts';

const BASE = {
  version: '1.0.1',
  build: '2',
  os: 'Android 14',
  arch: 'arm64-v8a',
  deviceModel: 'Xiaomi 22111317PI',
  listenerEnabled: true,
  listenerBound: true,
  smsAccess: true,
  transactionCount: 412,
  unrecognizedCount: 3,
};

const LABEL = 'Kharcha 1.0.1 (2)';
const TEXT = formatDiagnostics(BASE);

test('buildPrefilledBody contains template sections and diagnostics footer', () => {
  const body = buildPrefilledBody(TEXT);
  assert.ok(body.startsWith('### What happened'));
  assert.ok(body.includes('### Steps to reproduce'));
  assert.ok(body.includes('Kharcha 1.0.1 (2) · Android 14 · arm64-v8a'));
});

test('buildIssueUrl targets bug_report template with encoded params', () => {
  const url = buildIssueUrl(LABEL, TEXT);
  assert.ok(url.startsWith('https://github.com/AkashPriyadarshii/kharcha/issues/new?'));
  assert.ok(url.includes('template=bug_report.yml'));
  assert.ok(url.includes('title=Bug%3A+Kharcha+1.0.1+%282%29'));
  assert.ok(url.includes('diagnostics='));
  assert.ok(url.includes('Xiaomi+22111317PI'));
  assert.ok(url.length < MAX_REPORT_URL_LENGTH);
  assert.ok(!url.includes('labels='));
});

test('buildMailto addresses support email with subject template', () => {
  const url = buildMailto(LABEL, TEXT);
  assert.ok(url.startsWith('mailto:aakashpriyadarshii@gmail.com?'));
  assert.ok(url.includes('subject=Kharcha%201.0.1'));
  assert.ok(!url.includes('subject=Kharcha+'));
});

test('buildIssueUrl throws instead of exceeding length guard', () => {
  const huge = formatDiagnostics({ ...BASE, deviceModel: 'x'.repeat(9000) });
  assert.throws(() => buildIssueUrl(LABEL, huge), /too long/);
});

test('buildMailto throws instead of exceeding length guard', () => {
  const huge = formatDiagnostics({ ...BASE, deviceModel: 'x'.repeat(9000) });
  assert.throws(() => buildMailto(LABEL, huge), /too long/);
});
