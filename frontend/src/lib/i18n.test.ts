import { describe, expect, it } from 'vitest';
import {
  getIntlLocale,
  translate,
  translations,
  type TranslationKey,
} from './i18n';
import { formatUtcTimestamp } from './formatters';

function extractPlaceholders(template: string): string[] {
  const matches = template.match(/\{(\w+)\}/g) ?? [];
  return Array.from(new Set(matches)).sort();
}

describe('i18n', () => {
  it('maintains 100% key and placeholder parity between English and Thai dictionaries', () => {
    const enKeys = Object.keys(translations.en).sort() as TranslationKey[];
    const thKeys = Object.keys(translations.th).sort() as TranslationKey[];

    expect(thKeys).toEqual(enKeys);

    for (const key of enKeys) {
      const enVal = translations.en[key];
      const thVal = translations.th[key];
      expect(enVal.trim().length, `empty EN value for ${key}`).toBeGreaterThan(0);
      expect(thVal.trim().length, `empty TH value for ${key}`).toBeGreaterThan(0);
      expect(
        extractPlaceholders(thVal),
        `placeholder mismatch for ${key}`,
      ).toEqual(extractPlaceholders(enVal));
    }
  });

  it('interpolates parameters cleanly in both EN and TH', () => {
    expect(
      translate('en', 'trades.showingRange', { start: 1, end: 20, total: 42 }),
    ).toBe('Showing 1–20 of 42 trades');
    expect(
      translate('th', 'trades.showingRange', { start: 1, end: 20, total: 42 }),
    ).toBe('แสดง 1–20 จาก 42 รายการ');
  });

  it('formats Thai timestamps using Gregorian calendar years (never Buddhist Era 2569)', () => {
    const thaiLocale = getIntlLocale('th');
    expect(thaiLocale).toBe('th-TH-u-ca-gregory');
    const formatted = formatUtcTimestamp(
      '2026-11-30T11:12:00Z',
      'Asia/Bangkok',
      thaiLocale,
    );
    expect(formatted).toContain('2026');
    expect(formatted).not.toContain('2569');
  });
});
