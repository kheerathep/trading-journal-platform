/**
 * Pure string-based financial formatters and UTC timestamp utilities.
 * Never performs floating-point arithmetic on money strings.
 */

export type DecimalSign = 'positive' | 'negative' | 'zero';

function normalizeDecimalParts(raw: string): {
  negative: boolean;
  intPart: string;
  fracPart: string;
} | null {
  const trimmed = raw.trim();
  const match = /^([+-])?(\d+)(?:\.(\d+))?$/.exec(trimmed);
  if (!match) {
    return null;
  }
  const negative = match[1] === '-';
  const rawInt = (match[2] ?? '0').replace(/^0+(?=\d)/, '');
  const rawFrac = match[3] ?? '';
  return { negative, intPart: rawInt, fracPart: rawFrac };
}

export function getDecimalSign(raw: string | null | undefined): DecimalSign {
  if (!raw) return 'zero';
  const parsed = normalizeDecimalParts(raw);
  if (!parsed) return 'zero';
  const isZero =
    /^0*$/.test(parsed.intPart) && /^0*$/.test(parsed.fracPart);
  if (isZero) return 'zero';
  return parsed.negative ? 'negative' : 'positive';
}

function addGroupingCommas(intPart: string): string {
  return intPart.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
}

/**
 * Formats a decimal string to fixed decimal places using string truncation/rounding on digits only.
 */
function roundDecimalDigits(
  intPart: string,
  fracPart: string,
  decimals: number,
): { intPart: string; fracPart: string } {
  if (decimals <= 0) {
    const roundUp = fracPart.length > 0 && Number(fracPart[0]) >= 5;
    const roundedInt = roundUp ? (BigInt(intPart) + 1n).toString() : intPart;
    return { intPart: roundedInt, fracPart: '' };
  }

  if (fracPart.length <= decimals) {
    return { intPart, fracPart: fracPart.padEnd(decimals, '0') };
  }

  const keep = fracPart.slice(0, decimals);
  const nextDigit = Number(fracPart[decimals] ?? '0');
  if (nextDigit < 5) {
    return { intPart, fracPart: keep };
  }

  const combined = BigInt(intPart + keep) + 1n;
  const padded = combined.toString().padStart(decimals + 1, '0');
  return {
    intPart: padded.slice(0, padded.length - decimals),
    fracPart: padded.slice(padded.length - decimals),
  };
}

export function formatDecimalString(
  raw: string | null | undefined,
  decimals = 2,
): string {
  if (raw === null || raw === undefined || raw === '') return '—';
  const parsed = normalizeDecimalParts(raw);
  if (!parsed) return raw;
  const rounded = roundDecimalDigits(parsed.intPart, parsed.fracPart, decimals);
  const isZero = /^0*$/.test(rounded.intPart) && /^0*$/.test(rounded.fracPart);
  const prefix = parsed.negative && !isZero ? '-' : '';
  const body =
    decimals > 0
      ? `${addGroupingCommas(rounded.intPart)}.${rounded.fracPart}`
      : addGroupingCommas(rounded.intPart);
  return `${prefix}${body}`;
}

export function formatPriceString(raw: string | null | undefined): string {
  if (raw === null || raw === undefined || raw === '') return '—';
  const parsed = normalizeDecimalParts(raw);
  if (!parsed) return raw;
  const trimmedFrac = parsed.fracPart.replace(/0+$/, '');
  const minDecimals = BigInt(parsed.intPart) < 20n ? 4 : 2;
  const visibleFrac =
    trimmedFrac.length < minDecimals
      ? trimmedFrac.padEnd(minDecimals, '0')
      : trimmedFrac.slice(0, 5);
  const prefix = parsed.negative ? '-' : '';
  return `${prefix}${addGroupingCommas(parsed.intPart)}.${visibleFrac}`;
}

const CURRENCY_PREFIX: Record<string, string> = {
  USD: '$',
  EUR: '€',
  GBP: '£',
  JPY: '¥',
  THB: '฿',
};

export function formatMoney(
  raw: string | null | undefined,
  currency = 'USD',
  options?: { signed?: boolean; decimals?: number },
): string {
  if (raw === null || raw === undefined || raw === '') return '—';
  const parsed = normalizeDecimalParts(raw);
  if (!parsed) return raw;
  const decimals = options?.decimals ?? 2;
  const rounded = roundDecimalDigits(parsed.intPart, parsed.fracPart, decimals);
  const isZero = /^0*$/.test(rounded.intPart) && /^0*$/.test(rounded.fracPart);

  let sign = '';
  if (!isZero) {
    if (parsed.negative) sign = '-';
    else if (options?.signed) sign = '+';
  }

  const upperCurrency = currency.toUpperCase();
  const symbol = CURRENCY_PREFIX[upperCurrency];
  const numberPart =
    decimals > 0
      ? `${addGroupingCommas(rounded.intPart)}.${rounded.fracPart}`
      : addGroupingCommas(rounded.intPart);

  if (symbol) {
    return `${sign}${symbol}${numberPart}`;
  }
  return `${sign}${numberPart} ${upperCurrency}`;
}

/**
 * Computes (a + b) cleanly via BigInt decimal scaling without floating-point drift.
 */
export function addDecimalStrings(
  a: string | null | undefined,
  b: string | null | undefined,
  scale = 4,
): string | null {
  if (!a || !b) return null;
  const pa = normalizeDecimalParts(a);
  const pb = normalizeDecimalParts(b);
  if (!pa || !pb) return null;

  const factor = 10n ** BigInt(scale);
  const toScaled = (p: { negative: boolean; intPart: string; fracPart: string }) => {
    const frac = p.fracPart.slice(0, scale).padEnd(scale, '0');
    const magnitude = BigInt(p.intPart) * factor + BigInt(frac || '0');
    return p.negative ? -magnitude : magnitude;
  };

  const sum = toScaled(pa) + toScaled(pb);
  const negative = sum < 0n;
  const absSum = negative ? -sum : sum;
  const intOut = (absSum / factor).toString();
  const fracOut = (absSum % factor).toString().padStart(scale, '0');
  return `${negative ? '-' : ''}${intOut}.${fracOut}`;
}

/**
 * Computes (a - b) cleanly via BigInt decimal scaling without floating-point drift.
 */
export function subtractDecimalStrings(
  a: string | null | undefined,
  b: string | null | undefined,
  scale = 4,
): string | null {
  if (!a || !b) return null;
  const pa = normalizeDecimalParts(a);
  const pb = normalizeDecimalParts(b);
  if (!pa || !pb) return null;

  const factor = 10n ** BigInt(scale);
  const toScaled = (p: { negative: boolean; intPart: string; fracPart: string }) => {
    const frac = p.fracPart.slice(0, scale).padEnd(scale, '0');
    const magnitude = BigInt(p.intPart) * factor + BigInt(frac || '0');
    return p.negative ? -magnitude : magnitude;
  };

  const diff = toScaled(pa) - toScaled(pb);
  const negative = diff < 0n;
  const absDiff = negative ? -diff : diff;
  const intOut = (absDiff / factor).toString();
  const fracOut = (absDiff % factor).toString().padStart(scale, '0');
  return `${negative ? '-' : ''}${intOut}.${fracOut}`;
}

export function formatPercent(
  raw: string | null | undefined,
  decimals = 2,
): string {
  if (raw === null || raw === undefined || raw === '') return '—';
  return `${formatDecimalString(raw, decimals)}%`;
}

/**
 * Converts a percentage decimal string (e.g. "65.5000") to a discrete bar count [0..totalSegments]
 * using pure BigInt integer math (zero floating-point conversion).
 */
export function percentStringToSegments(
  percentRaw: string | null | undefined,
  totalSegments = 28,
): number {
  if (!percentRaw || totalSegments <= 0) return 0;
  const parsed = normalizeDecimalParts(percentRaw);
  if (!parsed || parsed.negative) return 0;

  // Scale percentage to 4 decimal places (100% = 1_000_000n)
  const frac = parsed.fracPart.slice(0, 4).padEnd(4, '0');
  const scaledPct = BigInt(parsed.intPart) * 10_000n + BigInt(frac || '0');
  if (scaledPct <= 0n) return 0;
  if (scaledPct >= 1_000_000n) return totalSegments;

  // Round half-up: (scaledPct * totalSegments + 500_000n) / 1_000_000n
  const count = (scaledPct * BigInt(totalSegments) + 500_000n) / 1_000_000n;
  const numeric = Number(count);
  return Math.max(0, Math.min(totalSegments, numeric));
}

/**
 * Formats a decimal ratio string (e.g. "0.8000") as a percentage string ("80%")
 * using pure string digit shifting — zero floating-point conversion.
 */
export function formatRatioAsPercent(raw: string | null | undefined): string {
  if (raw === null || raw === undefined || raw === '') return '—';
  const parsed = normalizeDecimalParts(raw);
  if (!parsed) return raw;
  const paddedFrac = parsed.fracPart.padEnd(2, '0');
  const shiftedInt = (parsed.intPart + paddedFrac.slice(0, 2)).replace(/^0+(?=\d)/, '');
  const remainingFrac = paddedFrac.slice(2).replace(/0+$/, '');
  return remainingFrac ? `${shiftedInt}.${remainingFrac}%` : `${shiftedInt}%`;
}

export function formatUtcTimestamp(
  iso: string | null | undefined,
  timeZone?: string,
  locale = 'en-GB',
): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  try {
    return new Intl.DateTimeFormat(locale, {
      year: 'numeric',
      month: 'short',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
      timeZone: timeZone || 'UTC',
    }).format(date);
  } catch {
    return new Intl.DateTimeFormat(locale, {
      year: 'numeric',
      month: 'short',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
      timeZone: 'UTC',
    }).format(date);
  }
}

export function formatShortChartLabel(
  iso: string,
  timeZone?: string,
  locale = 'en-GB',
): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  try {
    return new Intl.DateTimeFormat(locale, {
      month: 'short',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
      timeZone: timeZone || 'UTC',
    }).format(date);
  } catch {
    return iso.slice(5, 16).replace('T', ' ');
  }
}

export function toUtcDayStartIso(dateInput: string): string | undefined {
  if (!dateInput) return undefined;
  return `${dateInput}T00:00:00Z`;
}

export function toUtcDayEndIso(dateInput: string): string | undefined {
  if (!dateInput) return undefined;
  return `${dateInput}T23:59:59.999Z`;
}

/**
 * Formats a `YYYY-MM-DD` civil date key in the active Gregorian locale (e.g. `15 Dec 2026` or `15 ธ.ค. 2026`).
 */
export function formatDateKeyForDisplay(
  dateKey: string | null | undefined,
  locale = 'en-GB',
): string {
  if (!dateKey) return '';
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateKey);
  if (!match) return dateKey;
  const year = Number.parseInt(match[1]!, 10);
  const month = Number.parseInt(match[2]!, 10);
  const day = Number.parseInt(match[3]!, 10);
  const utcMidday = new Date(Date.UTC(year, month - 1, day, 12, 0, 0));
  if (Number.isNaN(utcMidday.getTime())) return dateKey;
  try {
    return new Intl.DateTimeFormat(locale, {
      day: '2-digit',
      month: 'short',
      year: 'numeric',
      timeZone: 'UTC',
    }).format(utcMidday);
  } catch {
    return dateKey;
  }
}

export function pnlColorClass(raw: string | null | undefined): string {
  const sign = getDecimalSign(raw);
  if (sign === 'positive') return 'text-profit';
  if (sign === 'negative') return 'text-loss';
  return 'text-mist';
}

export function formatHoldingDuration(seconds: string | number): string {
  const numeric = typeof seconds === 'number' ? seconds : Number(seconds);
  if (!Number.isFinite(numeric) || numeric <= 0) {
    return '—';
  }
  const total = Math.round(numeric);
  if (total < 60) {
    return `${total}s`;
  }
  const totalMinutes = Math.floor(total / 60);
  if (totalMinutes < 60) {
    return `${totalMinutes}m`;
  }
  const hours = Math.floor(totalMinutes / 60);
  const mins = totalMinutes % 60;
  if (hours < 24) {
    return mins > 0 ? `${hours}h ${mins}m` : `${hours}h`;
  }
  const days = Math.floor(hours / 24);
  const remHours = hours % 24;
  return remHours > 0 ? `${days}d ${remHours}h` : `${days}d`;
}
