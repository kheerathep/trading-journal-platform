import { Link } from 'react-router-dom';
import { Check, X } from 'lucide-react';
import { usePreferences } from '../context/PreferencesContext';
import {
  formatDecimalString,
  formatMoney,
  formatPercent,
  formatRatioAsPercent,
  getDecimalSign,
  percentStringToSegments,
  pnlColorClass,
} from '../lib/formatters';
import type { TranslationKey } from '../lib/i18n';
import { StatusBadge } from './ui/States';
import type {
  AccountRiskStatusResponse,
  RiskGuardrailStatus,
  RiskRuleProgress,
  RiskRuleType,
} from '../types/risk';

const TOTAL_METER_SEGMENTS = 28;

const RULE_TITLE_KEYS: Record<RiskRuleType, TranslationKey> = {
  MAX_DAILY_LOSS_AMT: 'guardrails.rule.MAX_DAILY_LOSS_AMT',
  MAX_DAILY_LOSS_PCT: 'guardrails.rule.MAX_DAILY_LOSS_PCT',
  MAX_CONSECUTIVE_LOSSES: 'guardrails.rule.MAX_CONSECUTIVE_LOSSES',
  MAX_DRAWDOWN_PCT: 'guardrails.rule.MAX_DRAWDOWN_PCT',
  MAX_POSITION_LOT: 'guardrails.rule.MAX_POSITION_LOT',
};

function getBarColorClass(status: RiskGuardrailStatus, hasLoss: boolean): string {
  if (status === 'PAUSED') return 'bg-slate-muted/55';
  if (status === 'BREACHED') return 'bg-loss';
  if (status === 'WARNING') return 'bg-amber-warn';
  return hasLoss ? 'bg-harbor-bright' : 'bg-profit';
}

function getPercentPillClass(status: RiskGuardrailStatus): string {
  switch (status) {
    case 'BREACHED':
      return 'border-loss/40 bg-loss/15 text-loss';
    case 'WARNING':
      return 'border-amber-warn/40 bg-amber-warn/15 text-amber-warn';
    case 'PAUSED':
      return 'border-hairline-strong bg-deck text-slate-muted';
    default:
      return 'border-profit/35 bg-profit/12 text-profit';
  }
}

function parseWholeInteger(raw: string): number {
  const clean = raw.trim().split('.')[0] ?? '0';
  const parsed = Number.parseInt(clean, 10);
  return Number.isFinite(parsed) && parsed >= 0 ? parsed : 0;
}

function RuleMeterCard({
  rule,
  currency,
}: {
  rule: RiskRuleProgress;
  currency: string;
}) {
  const { t } = usePreferences();

  const ruleTitle = RULE_TITLE_KEYS[rule.ruleType]
    ? t(RULE_TITLE_KEYS[rule.ruleType])
    : rule.ruleType;

  const formatRuleMetric = (value: string): string => {
    switch (rule.ruleType) {
      case 'MAX_DAILY_LOSS_AMT':
        return formatMoney(value, currency);
      case 'MAX_DAILY_LOSS_PCT':
      case 'MAX_DRAWDOWN_PCT':
        return formatPercent(value, 2);
      case 'MAX_POSITION_LOT':
        return t('guardrails.lotsUnit', { value: formatDecimalString(value, 2) });
      case 'MAX_CONSECUTIVE_LOSSES': {
        const count = formatDecimalString(value, 0);
        return count === '1'
          ? t('guardrails.lossSingular', { count })
          : t('guardrails.lossPlural', { count });
      }
      default:
        return value;
    }
  };

  const badge: { label: string; tone: 'profit' | 'amber' | 'loss' | 'neutral' } =
    rule.status === 'BREACHED'
      ? { label: t('common.breached'), tone: 'loss' }
      : rule.status === 'WARNING'
        ? { label: t('common.warning'), tone: 'amber' }
        : rule.status === 'PAUSED'
          ? { label: t('common.paused'), tone: 'neutral' }
          : { label: t('common.safe'), tone: 'profit' };

  const usedHasValue = getDecimalSign(rule.usedValue) === 'positive';
  const remainingIsZero = getDecimalSign(rule.remainingValue) === 'zero';
  const isDiscreteStreak =
    rule.ruleType === 'MAX_CONSECUTIVE_LOSSES' &&
    parseWholeInteger(rule.thresholdValue) > 0 &&
    parseWholeInteger(rule.thresholdValue) <= 10;

  const filledSegments = percentStringToSegments(
    rule.usedPct,
    TOTAL_METER_SEGMENTS,
  );
  const barColor = getBarColorClass(rule.status, usedHasValue);
  const streakLimit = isDiscreteStreak ? parseWholeInteger(rule.thresholdValue) : 0;
  const streakUsed = isDiscreteStreak ? parseWholeInteger(rule.usedValue) : 0;

  return (
    <div
      className={`flex flex-col justify-between px-5 py-5 ${
        !rule.active ? 'opacity-70' : ''
      }`}
    >
      {/* Top Label + Limit */}
      <div>
        <div className="flex items-start justify-between gap-2">
          <p className="text-sm font-medium text-mist">{ruleTitle}</p>
          <StatusBadge label={badge.label} tone={badge.tone} />
        </div>
        <p className="num mt-2 text-2xl font-semibold tracking-tight text-cream">
          {formatRuleMetric(rule.thresholdValue)}
        </p>
      </div>

      {/* Visual Progress Indicator (Segmented Bar OR Discrete Streak Capsules) */}
      <div className="my-5">
        {isDiscreteStreak ? (
          <div>
            <div className="mb-2 flex items-center justify-between text-[11px] text-slate-muted">
              <span>{t('guardrails.currentStreak')}</span>
              <span
                className={`num rounded-full border px-2 py-0.5 text-[11px] font-medium ${getPercentPillClass(rule.status)}`}
              >
                {streakUsed} / {streakLimit}
              </span>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              {Array.from({ length: streakLimit }, (_, idx) => {
                const isHit = idx < streakUsed;
                const slotTone = !rule.active
                  ? 'border-hairline-strong bg-deck text-slate-muted'
                  : isHit
                    ? rule.status === 'BREACHED'
                      ? 'border-loss/60 bg-loss/20 text-loss'
                      : rule.status === 'WARNING'
                        ? 'border-amber-warn/60 bg-amber-warn/20 text-amber-warn'
                        : 'border-harbor-bright/60 bg-harbor/25 text-seafoam'
                    : 'border-hairline-strong bg-abyss/60 text-slate-muted/50';
                return (
                  <div
                    key={idx}
                    title={
                      isHit
                        ? t('guardrails.lossSlotTitle', { n: idx + 1 })
                        : t('guardrails.allowanceSlotTitle', { n: idx + 1 })
                    }
                    className={`flex h-8 min-w-[44px] flex-1 items-center justify-center rounded-full border text-xs font-semibold transition-colors ${slotTone}`}
                  >
                    {isHit ? (
                      <X className="h-3.5 w-3.5" />
                    ) : (
                      <Check className="h-3.5 w-3.5 opacity-45" />
                    )}
                  </div>
                );
              })}
            </div>
          </div>
        ) : (
          <div>
            <div className="mb-2 flex items-center justify-between gap-2 text-[11px]">
              <span className="text-slate-muted">
                {rule.warningRatio
                  ? t('guardrails.warningAt', {
                      pct: formatRatioAsPercent(rule.warningRatio),
                    })
                  : t('guardrails.limitConsumption')}
              </span>
              <span
                className={`num rounded-full border px-2 py-0.5 text-[11px] font-medium ${getPercentPillClass(rule.status)}`}
              >
                {formatPercent(rule.usedPct, 1)}
              </span>
            </div>

            <div
              className="flex items-center gap-[3px]"
              role="progressbar"
              aria-label={ruleTitle}
              aria-valuenow={filledSegments}
              aria-valuemin={0}
              aria-valuemax={TOTAL_METER_SEGMENTS}
            >
              {Array.from({ length: TOTAL_METER_SEGMENTS }, (_, idx) => {
                const activeBar = idx < filledSegments;
                return (
                  <span
                    key={idx}
                    className={`h-6 flex-1 rounded-[2px] transition-colors ${
                      activeBar ? barColor : 'bg-deck/90'
                    }`}
                  />
                );
              })}
            </div>

            <div className="num mt-1.5 flex items-center justify-between text-[11px] text-slate-muted">
              <span>0%</span>
              <span>100%</span>
            </div>
          </div>
        )}
      </div>

      {/* Bottom Used & Remaining Summary */}
      <div className="flex flex-wrap items-center justify-between gap-2 border-t border-hairline/70 pt-3 text-xs">
        <span className="text-mist">
          {rule.ruleType === 'MAX_CONSECUTIVE_LOSSES'
            ? t('guardrails.streakLabel')
            : t('guardrails.usedLabel')}{' '}
          <span
            className={`num font-semibold ${
              usedHasValue
                ? rule.status === 'BREACHED'
                  ? 'text-loss'
                  : rule.status === 'WARNING'
                    ? 'text-amber-warn'
                    : 'text-cream'
                : 'text-cream'
            }`}
          >
            {formatRuleMetric(rule.usedValue)}
          </span>
        </span>

        <span className="text-mist">
          {t('guardrails.remainingLabel')}{' '}
          <span
            className={`num font-semibold ${
              remainingIsZero && rule.active ? 'text-loss' : 'text-cream'
            }`}
          >
            {formatRuleMetric(rule.remainingValue)}
          </span>
        </span>
      </div>
    </div>
  );
}

interface RiskGuardrailsStripProps {
  status: AccountRiskStatusResponse;
  showHeaderLink?: boolean;
}

export function RiskGuardrailsStrip({
  status,
  showHeaderLink = false,
}: RiskGuardrailsStripProps) {
  const { t } = usePreferences();
  const currency = status.currency || 'USD';
  const totalCards = 1 + status.rules.length;

  const gridColsClass =
    totalCards <= 2
      ? 'md:grid-cols-2'
      : totalCards === 3
        ? 'md:grid-cols-2 xl:grid-cols-3'
        : 'md:grid-cols-2 xl:grid-cols-4';

  const todayLossSign = getDecimalSign(status.todayDailyLossAmt);

  return (
    <section className="overflow-hidden rounded-[10px] border border-hairline bg-hull">
      {showHeaderLink ? (
        <div className="flex items-center justify-between border-b border-hairline px-5 py-3.5">
          <div>
            <h2 className="text-sm font-semibold text-cream">
              {t('guardrails.title')}
            </h2>
            <p className="text-xs text-slate-muted">
              {t('guardrails.subtitle', {
                date: status.localDate,
                tz: status.timezone,
              })}
            </p>
          </div>
          <Link
            to="/risk"
            className="text-xs font-medium text-seafoam underline-offset-4 hover:underline"
          >
            {t('guardrails.manageRules')}
          </Link>
        </div>
      ) : null}

      <div
        className={`grid grid-cols-1 divide-y divide-hairline md:divide-x md:divide-y-0 ${gridColsClass}`}
      >
        {/* Session Snapshot Card */}
        <div className="flex flex-col justify-between px-5 py-5">
          <div>
            <div className="flex items-start justify-between gap-2">
              <p className="text-sm font-medium text-mist">
                {t('guardrails.todayPnl')}
              </p>
              <span className="num rounded bg-deck px-2 py-0.5 text-[11px] text-mist">
                {status.localDate}
              </span>
            </div>
            <p
              className={`num mt-2 text-2xl font-semibold tracking-tight ${pnlColorClass(status.todayRealizedNetPnl)}`}
            >
              {formatMoney(status.todayRealizedNetPnl, currency, { signed: true })}
            </p>
          </div>

          <div className="my-5 space-y-2 text-xs">
            <div className="flex items-center justify-between">
              <span className="text-slate-muted">
                {t('guardrails.startOfDayBalance')}
              </span>
              <span className="num font-medium text-cream">
                {formatMoney(status.startOfDayBalance, currency)}
              </span>
            </div>
            <div className="flex items-center justify-between">
              <span className="text-slate-muted">{t('guardrails.todayDrawdown')}</span>
              <span
                className={`num font-medium ${
                  todayLossSign === 'positive' ? 'text-loss' : 'text-profit'
                }`}
              >
                {todayLossSign === 'positive'
                  ? `-${formatMoney(status.todayDailyLossAmt, currency)} (${formatPercent(status.todayDailyLossPct, 2)})`
                  : `${formatMoney('0', currency)} (0.00%)`}
              </span>
            </div>
            <div className="flex items-center justify-between">
              <span className="text-slate-muted">
                {t('guardrails.activeLosingStreak')}
              </span>
              <span
                className={`num font-medium ${
                  status.currentConsecutiveLosses > 0 ? 'text-amber-warn' : 'text-cream'
                }`}
              >
                {status.currentConsecutiveLosses === 1
                  ? t('guardrails.lossSingular', {
                      count: status.currentConsecutiveLosses,
                    })
                  : t('guardrails.lossPlural', {
                      count: status.currentConsecutiveLosses,
                    })}
              </span>
            </div>
          </div>

          <div className="flex items-center justify-between border-t border-hairline/70 pt-3 text-xs text-mist">
            <span>{t('guardrails.closedToday')}</span>
            <span className="num font-semibold text-cream">
              {status.todayClosedTrades === 1
                ? t('guardrails.tradeSingular', { count: status.todayClosedTrades })
                : t('guardrails.tradePlural', { count: status.todayClosedTrades })}
            </span>
          </div>
        </div>

        {/* One Meter Card per Configured Risk Rule */}
        {status.rules.map((rule) => (
          <RuleMeterCard key={rule.ruleId} rule={rule} currency={currency} />
        ))}
      </div>
    </section>
  );
}
