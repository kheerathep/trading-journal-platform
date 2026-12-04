import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Check, ChevronDown, ChevronUp, Plus, Trash2 } from 'lucide-react';
import { useAccount } from '../context/AccountContext';
import { usePreferences } from '../context/PreferencesContext';
import { useToast } from '../context/ToastContext';
import { apiClient } from '../lib/apiClient';
import {
  formatDecimalString,
  formatMoney,
  formatPercent,
  formatRatioAsPercent,
  formatUtcTimestamp,
} from '../lib/formatters';
import type { TranslationKey } from '../lib/i18n';
import {
  isValidPositiveDecimal,
  isValidPositiveInteger,
  isValidWarningRatio,
} from '../lib/validation';
import { Button } from '../components/ui/Button';
import { Modal } from '../components/ui/Modal';
import { SkeletonBlock } from '../components/ui/Skeleton';
import { RiskGuardrailsStrip } from '../components/RiskGuardrailsStrip';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  StatusBadge,
} from '../components/ui/States';
import { ApiRequestError } from '../types/api';
import type { AlertStatus, RiskRule, RiskRuleType } from '../types/risk';

const RULE_LABEL_KEYS: Record<RiskRuleType, TranslationKey> = {
  MAX_DAILY_LOSS_AMT: 'risk.rule.MAX_DAILY_LOSS_AMT',
  MAX_DAILY_LOSS_PCT: 'risk.rule.MAX_DAILY_LOSS_PCT',
  MAX_CONSECUTIVE_LOSSES: 'risk.rule.MAX_CONSECUTIVE_LOSSES',
  MAX_DRAWDOWN_PCT: 'risk.rule.MAX_DRAWDOWN_PCT',
  MAX_POSITION_LOT: 'risk.rule.MAX_POSITION_LOT',
};

interface CreateRuleFormValues {
  ruleType: 'MAX_DAILY_LOSS_AMT' | 'MAX_DAILY_LOSS_PCT' | 'MAX_CONSECUTIVE_LOSSES';
  thresholdValue: string;
  warningRatio: string;
  notifyChannels: 'IN_APP' | 'DISCORD' | 'IN_APP,DISCORD';
  active: boolean;
}

const DEFAULT_THRESHOLD_BY_TYPE: Record<
  CreateRuleFormValues['ruleType'],
  string
> = {
  MAX_DAILY_LOSS_AMT: '200.0000',
  MAX_DAILY_LOSS_PCT: '3.00',
  MAX_CONSECUTIVE_LOSSES: '3',
};

export function RiskMonitorPage() {
  const queryClient = useQueryClient();
  const { t, intlLocale } = usePreferences();
  const { showToast } = useToast();
  const {
    selectedAccount,
    selectedAccountId,
    isLoading: accountsLoading,
    isError: accountsError,
    error: accountsErrorObj,
    refetch: refetchAccounts,
  } = useAccount();

  const [statusFilter, setStatusFilter] = useState<AlertStatus | ''>('');
  const [createModalOpen, setCreateModalOpen] = useState(false);
  const [confirmDeleteRule, setConfirmDeleteRule] = useState<RiskRule | null>(null);
  const [expandedAlertIds, setExpandedAlertIds] = useState<Record<string, boolean>>({});
  const [actionError, setActionError] = useState<string | null>(null);

  const getRuleLabel = (ruleType: RiskRuleType): string =>
    RULE_LABEL_KEYS[ruleType] ? t(RULE_LABEL_KEYS[ruleType]) : ruleType;

  const formatRuleThreshold = (rule: RiskRule, currency: string): string => {
    switch (rule.ruleType) {
      case 'MAX_DAILY_LOSS_AMT':
        return formatMoney(rule.thresholdValue, currency);
      case 'MAX_DAILY_LOSS_PCT':
      case 'MAX_DRAWDOWN_PCT':
        return formatPercent(rule.thresholdValue, 2);
      case 'MAX_POSITION_LOT':
        return t('guardrails.lotsUnit', {
          value: formatDecimalString(rule.thresholdValue, 2),
        });
      case 'MAX_CONSECUTIVE_LOSSES': {
        const count = formatDecimalString(rule.thresholdValue, 0);
        return count === '1'
          ? t('guardrails.lossSingular', { count })
          : t('guardrails.lossPlural', { count });
      }
      default:
        return rule.thresholdValue;
    }
  };

  const formatObservedVsThreshold = (
    ruleType: RiskRuleType,
    observed: string,
    threshold: string,
    currency: string,
  ): string => {
    switch (ruleType) {
      case 'MAX_DAILY_LOSS_AMT':
        return `${formatMoney(observed, currency)} / ${formatMoney(threshold, currency)}`;
      case 'MAX_DAILY_LOSS_PCT':
      case 'MAX_DRAWDOWN_PCT':
        return `${formatPercent(observed, 2)} / ${formatPercent(threshold, 2)}`;
      case 'MAX_POSITION_LOT':
        return `${formatDecimalString(observed, 2)} / ${t('guardrails.lotsUnit', {
          value: formatDecimalString(threshold, 2),
        })}`;
      case 'MAX_CONSECUTIVE_LOSSES': {
        const obsCount = formatDecimalString(observed, 0);
        const thrCount = formatDecimalString(threshold, 0);
        const thrLabel =
          thrCount === '1'
            ? t('guardrails.lossSingular', { count: thrCount })
            : t('guardrails.lossPlural', { count: thrCount });
        return `${obsCount} / ${thrLabel}`;
      }
      default:
        return `${observed} / ${threshold}`;
    }
  };

  const createRuleSchema = useMemo(
    () =>
      z
        .object({
          ruleType: z.enum([
            'MAX_DAILY_LOSS_AMT',
            'MAX_DAILY_LOSS_PCT',
            'MAX_CONSECUTIVE_LOSSES',
          ]),
          thresholdValue: z.string().trim().min(1, t('risk.val.thresholdReq')),
          warningRatio: z
            .string()
            .trim()
            .refine(
              (val) => val === '' || isValidWarningRatio(val),
              t('risk.val.warningRatio'),
            ),
          notifyChannels: z.enum(['IN_APP', 'DISCORD', 'IN_APP,DISCORD']),
          active: z.boolean(),
        })
        .superRefine((val, ctx) => {
          if (val.ruleType === 'MAX_CONSECUTIVE_LOSSES') {
            if (!isValidPositiveInteger(val.thresholdValue, 1, 1000)) {
              ctx.addIssue({
                code: 'custom',
                message: t('risk.val.streakInt'),
                path: ['thresholdValue'],
              });
            }
            return;
          }

          if (val.ruleType === 'MAX_DAILY_LOSS_PCT') {
            if (!isValidPositiveDecimal(val.thresholdValue, { maxScaled: 1_000_000n })) {
              ctx.addIssue({
                code: 'custom',
                message: t('risk.val.pctRange'),
                path: ['thresholdValue'],
              });
            }
            return;
          }

          if (!isValidPositiveDecimal(val.thresholdValue)) {
            ctx.addIssue({
              code: 'custom',
              message: t('risk.val.positiveDec'),
              path: ['thresholdValue'],
            });
          }
        }),
    [t],
  );

  useEffect(() => {
    setActionError(null);
    setConfirmDeleteRule(null);
    setCreateModalOpen(false);
  }, [selectedAccountId]);

  const rulesQuery = useQuery({
    queryKey: ['risk-rules', selectedAccountId],
    queryFn: () => apiClient.risk.listRules(selectedAccountId!),
    enabled: Boolean(selectedAccountId),
  });

  const statusQuery = useQuery({
    queryKey: ['risk-status', selectedAccountId],
    queryFn: () => apiClient.risk.getAccountStatus(selectedAccountId!),
    enabled: Boolean(selectedAccountId),
    refetchInterval: 30_000,
  });

  const alertsQuery = useQuery({
    queryKey: ['risk-alerts', selectedAccountId, statusFilter],
    queryFn: () =>
      apiClient.risk.listAlerts({
        accountId: selectedAccountId!,
        status: statusFilter || undefined,
      }),
    enabled: Boolean(selectedAccountId),
    refetchInterval: 30_000,
  });

  const {
    register,
    handleSubmit,
    watch,
    setValue,
    clearErrors,
    reset,
    formState: { errors, dirtyFields, isSubmitting },
  } = useForm<CreateRuleFormValues>({
    resolver: zodResolver(createRuleSchema),
    defaultValues: {
      ruleType: 'MAX_DAILY_LOSS_AMT',
      thresholdValue: '200.0000',
      warningRatio: '0.80',
      notifyChannels: 'IN_APP,DISCORD',
      active: true,
    },
  });

  const selectedRuleType = watch('ruleType');

  const createRuleMutation = useMutation({
    mutationFn: (payload: { accountId: string; values: CreateRuleFormValues }) =>
      apiClient.risk.createRule(payload.accountId, {
        ruleType: payload.values.ruleType,
        thresholdValue: payload.values.thresholdValue,
        warningRatio: payload.values.warningRatio
          ? payload.values.warningRatio
          : undefined,
        notifyChannels: payload.values.notifyChannels,
        active: payload.values.active,
      }),
    onSuccess: (_res, variables) => {
      void queryClient.invalidateQueries({
        queryKey: ['risk-rules', variables.accountId],
      });
      void queryClient.invalidateQueries({
        queryKey: ['risk-status', variables.accountId],
      });
      if (variables.accountId !== selectedAccountId) return;
      setActionError(null);
      setCreateModalOpen(false);
      reset();
      showToast(t('risk.ruleCreatedToast'));
    },
    onError: (err, variables) => {
      if (variables.accountId !== selectedAccountId) return;
      setActionError(
        err instanceof ApiRequestError ? err.message : t('risk.createError'),
      );
    },
  });

  const toggleRuleMutation = useMutation({
    mutationFn: ({ ruleId, active }: { ruleId: string; active: boolean }) =>
      apiClient.risk.updateRule(ruleId, { active }),
    onSuccess: (_res, variables) => {
      setActionError(null);
      showToast(
        variables.active ? t('risk.ruleToggledOnToast') : t('risk.ruleToggledOffToast'),
        variables.active ? 'success' : 'info',
      );
      void queryClient.invalidateQueries({ queryKey: ['risk-rules', selectedAccountId] });
      void queryClient.invalidateQueries({ queryKey: ['risk-status', selectedAccountId] });
    },
    onError: (err) => {
      setActionError(
        err instanceof ApiRequestError ? err.message : t('risk.toggleError'),
      );
    },
  });

  const deleteRuleMutation = useMutation({
    mutationFn: apiClient.risk.deleteRule,
    onSuccess: () => {
      setActionError(null);
      setConfirmDeleteRule(null);
      showToast(t('risk.ruleDeletedToast'), 'info');
      void queryClient.invalidateQueries({ queryKey: ['risk-rules', selectedAccountId] });
      void queryClient.invalidateQueries({ queryKey: ['risk-status', selectedAccountId] });
    },
    onError: (err) => {
      setConfirmDeleteRule(null);
      if (err instanceof ApiRequestError && err.status === 409) {
        setActionError(t('risk.deleteHasAlerts'));
      } else {
        setActionError(
          err instanceof ApiRequestError ? err.message : t('risk.deleteError'),
        );
      }
    },
  });

  const acknowledgeMutation = useMutation({
    mutationFn: apiClient.risk.acknowledgeAlert,
    onSuccess: () => {
      setActionError(null);
      showToast(t('risk.alertAckToast'));
      void queryClient.invalidateQueries({ queryKey: ['risk-alerts'] });
    },
    onError: (err) => {
      setActionError(
        err instanceof ApiRequestError ? err.message : t('risk.ackError'),
      );
    },
  });

  if (accountsLoading) {
    return <LoadingState message={t('common.loadingAccounts')} />;
  }

  if (accountsError) {
    return (
      <ErrorBanner
        error={accountsErrorObj}
        title={t('common.couldNotLoadAccounts')}
        onRetry={refetchAccounts}
      />
    );
  }

  if (!selectedAccount || !selectedAccountId) {
    return (
      <EmptyState
        title={t('common.noAccountTitle')}
        description={t('risk.emptyAccountDesc')}
        action={
          <Link
            to="/connections"
            className="inline-flex h-9 items-center rounded-[6px] bg-harbor px-4 text-sm font-semibold text-on-solid transition-colors hover:bg-harbor-bright"
          >
            {t('common.openConnections')}
          </Link>
        }
      />
    );
  }

  const currency = selectedAccount.currency || 'USD';
  const timeZone = selectedAccount.timezone || 'UTC';
  const rules = rulesQuery.data ?? [];
  const alerts = alertsQuery.data ?? [];

  const toggleDigestExpand = (alertId: string, defaultOpen: boolean) => {
    setExpandedAlertIds((prev) => ({
      ...prev,
      [alertId]: !(prev[alertId] ?? defaultOpen),
    }));
  };

  const ruleTypeRegistration = register('ruleType');

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-cream">
            {t('risk.title')}
          </h1>
          <p className="mt-1 text-sm text-mist">
            {t('risk.subtitle', {
              account: selectedAccount.accountName,
              tz: timeZone,
            })}
          </p>
        </div>

        <Button
          variant="primary"
          onClick={() => {
            setActionError(null);
            reset();
            setCreateModalOpen(true);
          }}
        >
          <Plus className="h-3.5 w-3.5" />
          {t('risk.addRuleBtn')}
        </Button>
      </div>

      {actionError ? (
        <ErrorBanner
          error={new Error(actionError)}
          title={t('risk.actionNotice')}
          onRetry={() => setActionError(null)}
        />
      ) : null}

      {/* Live Risk Guardrails Meter Strip */}
      {statusQuery.isError ? (
        <ErrorBanner
          error={statusQuery.error}
          title={t('risk.errorGuardrails')}
          onRetry={() => void statusQuery.refetch()}
        />
      ) : statusQuery.data ? (
        <RiskGuardrailsStrip status={statusQuery.data} />
      ) : null}

      {/* Main Split: Rules (Left) + Alert Feed (Right) */}
      <div className="grid gap-6 lg:grid-cols-[0.95fr_1.45fr]">
        {/* Risk Rules Panel */}
        <section className="surface-card h-fit overflow-hidden">
          <div className="flex items-center justify-between border-b border-hairline px-5 py-4">
            <div>
              <h2 className="text-base font-semibold text-cream">
                {t('risk.rulesHeading')}
              </h2>
              <p className="mt-0.5 text-xs text-mist">{t('risk.rulesSubtitle')}</p>
            </div>
            <span className="num text-xs text-slate-muted">{rules.length}</span>
          </div>

          {rulesQuery.isLoading ? (
            <div
              role="status"
              aria-label={t('risk.loadingRules')}
              className="divide-y divide-hairline"
            >
              {Array.from({ length: 3 }, (_, idx) => (
                <div key={idx} className="flex items-center justify-between gap-4 px-5 py-4">
                  <div className="space-y-2">
                    <SkeletonBlock className="h-4 w-40" />
                    <SkeletonBlock className="h-3 w-52" />
                  </div>
                  <SkeletonBlock className="h-6 w-16 rounded-full" />
                </div>
              ))}
            </div>
          ) : rulesQuery.isError ? (
            <div className="p-4">
              <ErrorBanner
                error={rulesQuery.error}
                title={t('risk.errorRules')}
                onRetry={() => void rulesQuery.refetch()}
              />
            </div>
          ) : rules.length === 0 ? (
            <div className="px-5 py-10 text-center">
              <p className="text-sm font-medium text-cream">
                {t('risk.noRulesTitle')}
              </p>
              <p className="mt-1 text-xs text-mist">{t('risk.noRulesDesc')}</p>
            </div>
          ) : (
            <ul className="divide-y divide-hairline">
              {rules.map((rule) => {
                const isTogglingThis =
                  toggleRuleMutation.isPending &&
                  toggleRuleMutation.variables?.ruleId === rule.id;

                return (
                  <li
                    key={rule.id}
                    className="flex items-start justify-between gap-4 px-5 py-4"
                  >
                    <div className="min-w-0">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="text-sm font-semibold text-cream">
                          {getRuleLabel(rule.ruleType)}
                        </span>
                        <StatusBadge
                          label={rule.active ? t('common.active') : t('common.paused')}
                          tone={rule.active ? 'profit' : 'neutral'}
                        />
                      </div>

                      <div className="mt-1.5 flex flex-wrap gap-x-4 gap-y-1 text-xs text-mist">
                        <span>
                          {t('risk.limitLabel')}{' '}
                          <span className="num font-medium text-cream">
                            {formatRuleThreshold(rule, currency)}
                          </span>
                        </span>
                        {rule.warningRatio ? (
                          <span>
                            {t('risk.warningLabel')}{' '}
                            <span className="num text-amber-warn">
                              {formatRatioAsPercent(rule.warningRatio)}
                            </span>
                          </span>
                        ) : null}
                        {rule.notifyChannels ? (
                          <span className="text-slate-muted">{rule.notifyChannels}</span>
                        ) : null}
                      </div>
                    </div>

                    <div className="flex shrink-0 items-center gap-2.5">
                      <button
                        type="button"
                        role="switch"
                        aria-checked={rule.active}
                        aria-label={t('risk.toggleAria', {
                          rule: getRuleLabel(rule.ruleType),
                        })}
                        disabled={isTogglingThis}
                        onClick={() =>
                          toggleRuleMutation.mutate({
                            ruleId: rule.id,
                            active: !rule.active,
                          })
                        }
                        className={`relative inline-flex h-6 w-11 shrink-0 cursor-pointer items-center rounded-full border transition-colors disabled:opacity-60 ${
                          rule.active
                            ? 'border-harbor-bright bg-harbor'
                            : 'border-hairline-strong bg-deck'
                        }`}
                      >
                        <span
                          className={`inline-block h-4 w-4 transform rounded-full transition-transform ${
                            rule.active
                              ? 'translate-x-5 bg-on-solid'
                              : 'translate-x-1 bg-slate-muted'
                          }`}
                        />
                      </button>

                      <button
                        type="button"
                        aria-label={t('risk.deleteAria', {
                          rule: getRuleLabel(rule.ruleType),
                        })}
                        disabled={deleteRuleMutation.isPending}
                        onClick={() => {
                          setActionError(null);
                          setConfirmDeleteRule(rule);
                        }}
                        className="rounded-[6px] p-1.5 text-slate-muted transition-colors hover:bg-loss/15 hover:text-loss disabled:opacity-50"
                      >
                        <Trash2 className="h-4 w-4" />
                      </button>
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </section>

        {/* Alert Feed Panel */}
        <section className="surface-card overflow-hidden">
          <div className="flex flex-col gap-3 border-b border-hairline px-5 py-4 sm:flex-row sm:items-center sm:justify-between">
            <div>
              <h2 className="text-base font-semibold text-cream">
                {t('risk.feedHeading')}
              </h2>
              <p className="mt-0.5 text-xs text-mist">{t('risk.feedSubtitle')}</p>
            </div>

            <div className="inline-flex rounded-[6px] border border-hairline-strong bg-abyss p-0.5 text-xs">
              {(
                [
                  { value: '', label: t('common.all') },
                  { value: 'OPEN', label: t('common.open') },
                  { value: 'ACKNOWLEDGED', label: t('common.acknowledged') },
                ] as const
              ).map((option) => (
                <button
                  key={option.value || 'all'}
                  type="button"
                  onClick={() => setStatusFilter(option.value)}
                  className={`rounded-[4px] px-2.5 py-1 font-medium transition-colors ${
                    statusFilter === option.value
                      ? 'bg-deck text-cream'
                      : 'text-mist hover:text-cream'
                  }`}
                >
                  {option.label}
                </button>
              ))}
            </div>
          </div>

          {alertsQuery.isLoading ? (
            <div
              role="status"
              aria-label={t('risk.loadingAlerts')}
              className="divide-y divide-hairline"
            >
              {Array.from({ length: 3 }, (_, idx) => (
                <div key={idx} className="space-y-2.5 px-5 py-4">
                  <SkeletonBlock className="h-4 w-56" />
                  <SkeletonBlock className="h-3 w-full max-w-md" />
                  <SkeletonBlock className="h-3 w-72" />
                </div>
              ))}
            </div>
          ) : alertsQuery.isError ? (
            <div className="p-5">
              <ErrorBanner
                error={alertsQuery.error}
                title={t('risk.errorAlerts')}
                onRetry={() => void alertsQuery.refetch()}
              />
            </div>
          ) : alerts.length === 0 ? (
            <div className="px-6 py-12 text-center">
              <p className="text-sm font-medium text-cream">
                {statusFilter === 'OPEN'
                  ? t('risk.noOpenAlerts')
                  : statusFilter === 'ACKNOWLEDGED'
                    ? t('risk.noAckAlerts')
                    : t('risk.noAlertsYet')}
              </p>
              <p className="mt-1 text-xs text-mist">{t('risk.noAlertsDesc')}</p>
            </div>
          ) : (
            <ul className="divide-y divide-hairline">
              {alerts.map((alert) => {
                const isOpen = alert.alertStatus === 'OPEN';
                const isDigestOpen = expandedAlertIds[alert.id] ?? isOpen;
                const isAcknowledgingThis =
                  acknowledgeMutation.isPending &&
                  acknowledgeMutation.variables === alert.id;

                return (
                  <li
                    key={alert.id}
                    className={`border-l-3 px-5 py-4 ${
                      alert.severity === 'CRITICAL'
                        ? 'border-l-loss'
                        : 'border-l-amber-warn'
                    }`}
                  >
                    <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
                      <div className="min-w-0">
                        <div className="flex flex-wrap items-center gap-2">
                          <h3 className="text-sm font-semibold text-cream">{alert.title}</h3>
                          <StatusBadge
                            label={
                              alert.severity === 'CRITICAL'
                                ? t('common.critical')
                                : t('common.warning')
                            }
                            tone={alert.severity === 'CRITICAL' ? 'loss' : 'amber'}
                          />
                          <StatusBadge
                            label={isOpen ? t('common.open') : t('common.acknowledged')}
                            tone={isOpen ? 'sky' : 'neutral'}
                          />
                        </div>

                        <p className="mt-1.5 max-w-[70ch] text-xs leading-relaxed text-mist">
                          {alert.details}
                        </p>

                        <div className="mt-2.5 flex flex-wrap gap-x-4 gap-y-1 text-xs text-slate-muted">
                          <span>
                            {t('risk.observedLabel')}{' '}
                            <span className="num text-cream">
                              {formatObservedVsThreshold(
                                alert.ruleType,
                                alert.observedValue,
                                alert.thresholdValue,
                                currency,
                              )}
                            </span>
                          </span>
                          <span>
                            {t('risk.periodLabel')}{' '}
                            <span className="num text-mist">{alert.periodKey}</span>
                          </span>
                          <span>
                            {t('risk.triggeredLabel')}{' '}
                            <span className="num text-mist">
                              {formatUtcTimestamp(
                                alert.triggeredAtUtc,
                                timeZone,
                                intlLocale,
                              )}
                            </span>
                          </span>
                          <span>
                            {t('risk.deliveryLabel')}{' '}
                            <span className="num text-mist">
                              {alert.deliveryStatus}
                              {alert.deliveryAttempts > 0
                                ? ` (${alert.deliveryAttempts})`
                                : ''}
                            </span>
                          </span>
                        </div>
                      </div>

                      {isOpen ? (
                        <Button
                          variant="secondary"
                          size="sm"
                          disabled={isAcknowledgingThis}
                          onClick={() => acknowledgeMutation.mutate(alert.id)}
                        >
                          <Check className="h-3.5 w-3.5 text-profit" />
                          {isAcknowledgingThis
                            ? t('risk.acknowledging')
                            : t('risk.acknowledge')}
                        </Button>
                      ) : null}
                    </div>

                    {alert.aiSummary ? (
                      <div className="mt-3 rounded-[8px] border border-hairline bg-abyss/60">
                        <button
                          type="button"
                          aria-expanded={isDigestOpen}
                          onClick={() => toggleDigestExpand(alert.id, isOpen)}
                          className="flex w-full items-center justify-between px-3.5 py-2 text-xs font-medium text-seafoam hover:text-cream"
                        >
                          <span>{t('risk.digestSummary')}</span>
                          {isDigestOpen ? (
                            <ChevronUp className="h-3.5 w-3.5" />
                          ) : (
                            <ChevronDown className="h-3.5 w-3.5" />
                          )}
                        </button>
                        {isDigestOpen ? (
                          <pre className="max-w-[70ch] whitespace-pre-wrap border-t border-hairline px-3.5 py-3 font-sans text-xs leading-relaxed text-cream">
                            {alert.aiSummary}
                          </pre>
                        ) : null}
                      </div>
                    ) : null}
                  </li>
                );
              })}
            </ul>
          )}
        </section>
      </div>

      {/* Delete Rule Confirmation Modal */}
      <Modal
        open={Boolean(confirmDeleteRule)}
        onClose={() => setConfirmDeleteRule(null)}
        title={t('risk.deleteTitle')}
        subtitle={
          confirmDeleteRule
            ? `${getRuleLabel(confirmDeleteRule.ruleType)} — ${formatRuleThreshold(confirmDeleteRule, currency)}`
            : undefined
        }
        size="md"
      >
        <div className="space-y-4">
          <p className="text-sm leading-relaxed text-mist">{t('risk.deleteBody')}</p>
          <div className="flex justify-end gap-2 border-t border-hairline pt-4">
            <Button variant="secondary" onClick={() => setConfirmDeleteRule(null)}>
              {t('common.cancel')}
            </Button>
            <Button
              variant="danger"
              disabled={deleteRuleMutation.isPending}
              onClick={() => {
                if (!confirmDeleteRule) return;
                deleteRuleMutation.mutate(confirmDeleteRule.id);
              }}
            >
              {deleteRuleMutation.isPending
                ? t('common.deleting')
                : t('risk.deleteConfirm')}
            </Button>
          </div>
        </div>
      </Modal>

      {/* Add Risk Rule Modal */}
      <Modal
        open={createModalOpen}
        onClose={() => setCreateModalOpen(false)}
        title={t('risk.createTitle')}
        subtitle={t('risk.createSubtitle', { account: selectedAccount.accountName })}
        size="md"
      >
        <form
          onSubmit={handleSubmit((values) =>
            createRuleMutation.mutate({
              accountId: selectedAccountId,
              values,
            }),
          )}
          className="space-y-4"
          noValidate
        >
          <div>
            <label htmlFor="rule-type" className="block text-xs font-medium text-cream">
              {t('risk.ruleTypeLabel')}
            </label>
            <select
              id="rule-type"
              {...ruleTypeRegistration}
              onChange={(e) => {
                void ruleTypeRegistration.onChange(e);
                const nextType = e.target.value as CreateRuleFormValues['ruleType'];
                clearErrors('thresholdValue');
                if (!dirtyFields.thresholdValue) {
                  setValue('thresholdValue', DEFAULT_THRESHOLD_BY_TYPE[nextType], {
                    shouldDirty: false,
                  });
                }
              }}
              className="mt-1.5 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-sm text-cream"
            >
              <option value="MAX_DAILY_LOSS_AMT">{t('risk.optDailyAmt')}</option>
              <option value="MAX_DAILY_LOSS_PCT">{t('risk.optDailyPct')}</option>
              <option value="MAX_CONSECUTIVE_LOSSES">{t('risk.optStreak')}</option>
            </select>
          </div>

          <div>
            <label htmlFor="rule-threshold" className="block text-xs font-medium text-cream">
              {selectedRuleType === 'MAX_DAILY_LOSS_AMT'
                ? t('risk.thresholdAmtLabel', { currency })
                : selectedRuleType === 'MAX_DAILY_LOSS_PCT'
                  ? t('risk.thresholdPctLabel')
                  : t('risk.thresholdStreakLabel')}
            </label>
            <input
              id="rule-threshold"
              type="text"
              inputMode={
                selectedRuleType === 'MAX_CONSECUTIVE_LOSSES' ? 'numeric' : 'decimal'
              }
              {...register('thresholdValue')}
              placeholder={DEFAULT_THRESHOLD_BY_TYPE[selectedRuleType]}
              className="num mt-1.5 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream"
            />
            {errors.thresholdValue ? (
              <p className="mt-1 text-xs text-loss">{errors.thresholdValue.message}</p>
            ) : null}
          </div>

          <div>
            <label htmlFor="rule-warning" className="block text-xs font-medium text-cream">
              {t('risk.warningRatioLabel')}
            </label>
            <input
              id="rule-warning"
              type="text"
              inputMode="decimal"
              {...register('warningRatio')}
              placeholder="0.80"
              className="num mt-1.5 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream"
            />
            <p className="mt-1 text-[11px] text-slate-muted">
              {t('risk.warningRatioHint')}
            </p>
            {errors.warningRatio ? (
              <p className="mt-1 text-xs text-loss">{errors.warningRatio.message}</p>
            ) : null}
          </div>

          <div>
            <label htmlFor="rule-channels" className="block text-xs font-medium text-cream">
              {t('risk.deliveryChannelLabel')}
            </label>
            <select
              id="rule-channels"
              {...register('notifyChannels')}
              className="mt-1.5 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-sm text-cream"
            >
              <option value="IN_APP,DISCORD">{t('risk.channelBoth')}</option>
              <option value="IN_APP">{t('risk.channelInApp')}</option>
              <option value="DISCORD">{t('risk.channelDiscord')}</option>
            </select>
          </div>

          <label className="flex items-center gap-2.5 text-xs text-cream">
            <input
              type="checkbox"
              {...register('active')}
              className="h-4 w-4 rounded border-hairline-strong bg-deck accent-harbor"
            />
            {t('risk.enableImmediately')}
          </label>

          <div className="flex justify-end gap-2 border-t border-hairline pt-4">
            <Button variant="secondary" onClick={() => setCreateModalOpen(false)}>
              {t('common.cancel')}
            </Button>
            <Button
              type="submit"
              variant="primary"
              disabled={isSubmitting || createRuleMutation.isPending}
            >
              {createRuleMutation.isPending
                ? t('common.saving')
                : t('risk.createSubmit')}
            </Button>
          </div>
        </form>
      </Modal>
    </div>
  );
}
