/**
 * String-scaled BigInt validation helpers for decimal and integer inputs.
 * Mirrors backend Bean Validation bounds without IEEE-754 floating-point conversions.
 */

export function parseScaledDecimal(raw: string, scale = 4): bigint | null {
  const trimmed = raw.trim();
  const match = /^(\d+)(?:\.(\d+))?$/.exec(trimmed);
  if (!match) return null;

  const intPart = match[1] ?? '';
  const fracPart = match[2] ?? '';
  if (fracPart.length > scale) return null;

  return BigInt(intPart + fracPart.padEnd(scale, '0'));
}

export function isValidPositiveDecimal(
  raw: string,
  options?: { maxIntegerDigits?: number; maxScaled?: bigint; minScaled?: bigint },
): boolean {
  const trimmed = raw.trim();
  const match = /^(\d+)(?:\.(\d{1,4}))?$/.exec(trimmed);
  if (!match) return false;

  const intPart = (match[1] ?? '').replace(/^0+(?=\d)/, '');
  const maxIntegerDigits = options?.maxIntegerDigits ?? 15;
  if (intPart.length > maxIntegerDigits) return false;

  const scaled = parseScaledDecimal(trimmed, 4);
  if (scaled === null) return false;

  const minScaled = options?.minScaled ?? 1n;
  if (scaled < minScaled) return false;
  if (options?.maxScaled !== undefined && scaled > options.maxScaled) return false;

  return true;
}

export function isValidWarningRatio(raw: string): boolean {
  return isValidPositiveDecimal(raw, {
    maxIntegerDigits: 1,
    minScaled: 100n,  // 0.0100
    maxScaled: 9900n, // 0.9900
  });
}

export function isValidPositiveInteger(
  raw: string,
  min = 1,
  max = Number.MAX_SAFE_INTEGER,
): boolean {
  const trimmed = raw.trim();
  if (!/^[1-9]\d*$/.test(trimmed)) return false;
  const parsed = Number.parseInt(trimmed, 10);
  return Number.isSafeInteger(parsed) && parsed >= min && parsed <= max;
}
