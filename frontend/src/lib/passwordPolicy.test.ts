import { describe, expect, it } from 'vitest';
import { evaluatePassword, STRONG_PASSWORD_REGEX } from './passwordPolicy';

describe('passwordPolicy', () => {
  it('returns Empty evaluation for an empty password', () => {
    const result = evaluatePassword('');
    expect(result.allPassed).toBe(false);
    expect(result.strengthLevel).toBe(0);
    expect(result.strengthLabel).toBe('Empty');
    expect(result.checks.every((c) => !c.passed)).toBe(true);
  });

  it('rejects weak passwords missing required character classes or containing spaces', () => {
    const invalidCases = [
      'Aa1!bcd',          // 7 chars
      'lowercase1!23',    // missing uppercase
      'UPPERCASE1!23',    // missing lowercase
      'NoDigitsHere!',    // missing number
      'NoSpecialChar123', // missing special
      'Strong Pass!2026', // whitespace
      `Aa1!${'x'.repeat(125)}`, // 129 chars (> 128)
    ];

    for (const candidate of invalidCases) {
      expect(STRONG_PASSWORD_REGEX.test(candidate)).toBe(false);
      expect(evaluatePassword(candidate).allPassed).toBe(false);
    }
  });

  it('rates compliant 8–11 character passwords as Good and 12+ character passwords as Strong', () => {
    const good = evaluatePassword('Aa1!bcde');
    expect(STRONG_PASSWORD_REGEX.test('Aa1!bcde')).toBe(true);
    expect(good.allPassed).toBe(true);
    expect(good.strengthLevel).toBe(3);
    expect(good.strengthLabel).toBe('Good');

    const strong = evaluatePassword('MeridianDesk#2026');
    expect(STRONG_PASSWORD_REGEX.test('MeridianDesk#2026')).toBe(true);
    expect(strong.allPassed).toBe(true);
    expect(strong.strengthLevel).toBe(4);
    expect(strong.strengthLabel).toBe('Strong');
  });

  it('accepts maximum 128-character strong password', () => {
    const maxLen = `Aa1!${'k'.repeat(124)}`;
    expect(maxLen.length).toBe(128);
    expect(STRONG_PASSWORD_REGEX.test(maxLen)).toBe(true);
    expect(evaluatePassword(maxLen).allPassed).toBe(true);
  });
});
