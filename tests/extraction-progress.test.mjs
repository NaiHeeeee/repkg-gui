import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { computeOverallExtractionPercent, isExtractionCancelledError } from '../src/lib/extraction-progress.ts';

test('single-file progress returns null while unknown and exact integer percentage once known', () => {
  assert.equal(computeOverallExtractionPercent(1, 1, 0, 0), null);
  assert.equal(computeOverallExtractionPercent(1, 1, 0, 4), 0);
  assert.equal(computeOverallExtractionPercent(1, 1, 2, 4), 50);
  assert.equal(computeOverallExtractionPercent(1, 1, 4, 4), 100);
  assert.equal(computeOverallExtractionPercent(1, 1, 9, 4), 100);
});

test('multi-file progress avoids floating-point truncation and stays smooth across file transitions', () => {
  assert.equal(computeOverallExtractionPercent(1, 4, 0, 0), null);
  assert.equal(computeOverallExtractionPercent(2, 4, 0, 0), 25);
  assert.equal(computeOverallExtractionPercent(2, 4, 5, 10), 37);
  assert.equal(computeOverallExtractionPercent(29, 100, 1, 1), 29);
  assert.equal(computeOverallExtractionPercent(57, 100, 1, 1), 57);
  assert.equal(computeOverallExtractionPercent(7, 10, 1, 1), 70);
  assert.equal(computeOverallExtractionPercent(4, 4, 10, 10), 100);
});

test('cancellation error detection recognizes backend extract_cancelled error', () => {
  assert.equal(isExtractionCancelledError('extract_cancelled'), true);
  assert.equal(isExtractionCancelledError(new Error('extract_cancelled')), true);
  assert.equal(isExtractionCancelledError('提取失败: IO error'), false);
});

test('all four desktop locales keep matching keys for extraction progress', () => {
  const flatten = (obj, prefix = '') => Object.entries(obj).flatMap(([k, v]) => (
    v && typeof v === 'object' ? flatten(v, `${prefix}${k}.`) : [`${prefix}${k}`]
  )).sort();
  const base = flatten(JSON.parse(readFileSync('src/i18n/locales/zh-CN.json', 'utf8')));
  for (const locale of ['en-US', 'zh-TW', 'ja-JP']) {
    const keys = flatten(JSON.parse(readFileSync(`src/i18n/locales/${locale}.json`, 'utf8')));
    assert.deepEqual(keys, base, `locale mismatch: ${locale}`);
  }
});
