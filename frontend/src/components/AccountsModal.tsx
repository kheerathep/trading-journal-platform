import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Archive, ChevronDown, ChevronRight, Lock, Pencil, Plus } from 'lucide-react';
import { Modal } from './ui/Modal';
import { ErrorBanner, StatusBadge } from './ui/States';
import { useAccount } from '../context/AccountContext';
import { usePreferences } from '../context/PreferencesContext';
import { useToast } from '../context/ToastContext';
import { Button } from './ui/Button';
import { apiClient } from '../lib/apiClient';
import { formatMoney, getDecimalSign } from '../lib/formatters';
import type { TranslationKey } from '../lib/i18n';
import { ApiRequestError } from '../types/api';
import type {
  AccountType,
  SourceType,
  TradingAccount,
} from '../types/account';
import type { Mt5Connection } from '../types/mt5';

const COMMON_TIMEZONES = [
  'UTC',
  'Asia/Bangkok',
  'Asia/Singapore',
  'Asia/Tokyo',
  'Europe/London',
  'Europe/Frankfurt',
  'America/New_York',
  'America/Chicago',
  'Australia/Sydney',
];

function isValidIanaTimezone(tz: string): boolean {
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: tz });
    return true;
  } catch {
    return false;
  }
}

function buildAccountFormSchema(
  mode: 'create' | 'edit',
  isIdentityLocked: boolean,
  t: (key: TranslationKey) => string,
) {
  return z
    .object({
      accountName: z
        .string()
        .trim()
        .min(1, t('accounts.val.nameReq'))
        .max(100, t('accounts.val.max100')),
      brokerName: z.string().trim().max(100, t('accounts.val.max100')),
      sourceType: z.enum(['MT5_SYNC', 'MANUAL']),
      accountType: z.enum(['PERSONAL', 'DEMO', 'PROP', 'OTHER']),
      mt5Server: z.string().trim().max(100, t('accounts.val.max100')),
      mt5Login: z.string().trim().max(64, t('accounts.val.max64')),
      currency: z
        .string()
        .trim()
        .regex(/^[A-Za-z]{3}$/, t('accounts.val.currency')),
      timezone: z
        .string()
        .trim()
        .min(1, t('accounts.val.tzReq'))
        .max(64, t('accounts.val.max64'))
        .refine(isValidIanaTimezone, t('accounts.val.tzValid')),
      initialBalance: z
        .string()
        .trim()
        .refine(
          (val) => val === '' || /^\d{1,15}(?:\.\d{1,4})?$/.test(val),
          t('accounts.val.balance'),
        ),
    })
    .superRefine((val, ctx) => {
      if (val.sourceType !== 'MT5_SYNC' || isIdentityLocked) {
        return;
      }
      if (!val.mt5Server) {
        ctx.addIssue({
          code: 'custom',
          message: t('accounts.val.serverReq'),
          path: ['mt5Server'],
        });
      }
      if (mode === 'create' && !val.mt5Login) {
        ctx.addIssue({
          code: 'custom',
          message: t('accounts.val.loginReq'),
          path: ['mt5Login'],
        });
        return;
      }
      if (val.mt5Login && !/^\d{1,32}$/.test(val.mt5Login)) {
        ctx.addIssue({
          code: 'custom',
          message: t('accounts.val.loginDigits'),
          path: ['mt5Login'],
        });
      }
    });
}

type AccountFormValues = z.infer<ReturnType<typeof buildAccountFormSchema>>;

function hasSyncedMt5Telemetry(
  account: TradingAccount,
  connection?: Mt5Connection,
): boolean {
  if (account.sourceType !== 'MT5_SYNC') return false;
  return Boolean(
    account.accountMode ||
      connection?.lastHeartbeatAtUtc ||
      connection?.lastSuccessfulSyncAtUtc ||
      connection?.connectionStatus === 'CONNECTED' ||
      connection?.connectionStatus === 'ERROR',
  );
}

interface AccountFormViewProps {
  mode: 'create' | 'edit';
  editingAccount: TradingAccount | null;
  isIdentityLocked: boolean;
  isSaving: boolean;
  onCancel: () => void;
  onSave: (values: AccountFormValues) => Promise<void>;
}

function AccountFormView({
  mode,
  editingAccount,
  isIdentityLocked,
  isSaving,
  onCancel,
  onSave,
}: AccountFormViewProps) {
  const { t } = usePreferences();
  const schema = useMemo(
    () => buildAccountFormSchema(mode, isIdentityLocked, t),
    [mode, isIdentityLocked, t],
  );

  const {
    register,
    handleSubmit,
    watch,
    formState: { errors, isSubmitting },
  } = useForm<AccountFormValues>({
    resolver: zodResolver(schema),
    defaultValues:
      mode === 'edit' && editingAccount
        ? {
            accountName: editingAccount.accountName,
            brokerName: editingAccount.brokerName ?? '',
            sourceType: editingAccount.sourceType,
            accountType: editingAccount.accountType,
            mt5Server: editingAccount.mt5Server ?? '',
            mt5Login: '',
            currency: editingAccount.currency,
            timezone: editingAccount.timezone,
            initialBalance: editingAccount.initialBalance,
          }
        : {
            accountName: '',
            brokerName: '',
            sourceType: 'MT5_SYNC',
            accountType: 'DEMO',
            mt5Server: '',
            mt5Login: '',
            currency: 'USD',
            timezone: 'Asia/Bangkok',
            initialBalance: '0.0000',
          },
  });

  const watchedSourceType = watch('sourceType');
  const hasNonZeroBaseline =
    mode === 'edit' && editingAccount
      ? getDecimalSign(editingAccount.initialBalance) !== 'zero'
      : false;
  const [showAdvancedBaseline, setShowAdvancedBaseline] = useState(hasNonZeroBaseline);
  const isAdvancedExpanded = showAdvancedBaseline || Boolean(errors.initialBalance);

  return (
    <form onSubmit={handleSubmit(onSave)} className="space-y-4" noValidate>
      <div className="grid gap-4 sm:grid-cols-2">
        <div>
          <label htmlFor="acc-name" className="block text-xs font-medium text-cream">
            {t('accounts.nameLabel')}
          </label>
          <input
            id="acc-name"
            type="text"
            {...register('accountName')}
            placeholder="IC Markets Demo 10k"
            className="mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted"
          />
          {errors.accountName ? (
            <p className="mt-1 text-xs text-loss">{errors.accountName.message}</p>
          ) : null}
        </div>

        <div>
          <label htmlFor="acc-broker" className="block text-xs font-medium text-cream">
            {t('accounts.brokerLabel')}
          </label>
          <input
            id="acc-broker"
            type="text"
            {...register('brokerName')}
            placeholder="IC Markets"
            className="mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted"
          />
          {errors.brokerName ? (
            <p className="mt-1 text-xs text-loss">{errors.brokerName.message}</p>
          ) : null}
        </div>

        <div>
          <label htmlFor="acc-source" className="block text-xs font-medium text-cream">
            {t('accounts.sourceLabel')}
          </label>
          <select
            id="acc-source"
            {...register('sourceType')}
            disabled={mode === 'edit'}
            className="mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-sm text-cream disabled:cursor-not-allowed disabled:opacity-60"
          >
            <option value="MT5_SYNC">{t('accounts.sourceMt5')}</option>
            <option value="MANUAL">{t('accounts.sourceManual')}</option>
          </select>
        </div>

        <div>
          <label htmlFor="acc-type" className="block text-xs font-medium text-cream">
            {t('accounts.typeLabel')}
          </label>
          <select
            id="acc-type"
            {...register('accountType')}
            className="mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-sm text-cream"
          >
            <option value="DEMO">{t('accounts.typeDemo')}</option>
            <option value="PERSONAL">{t('accounts.typePersonal')}</option>
            <option value="PROP">{t('accounts.typeProp')}</option>
            <option value="OTHER">{t('accounts.typeOther')}</option>
          </select>
        </div>

        {watchedSourceType === 'MT5_SYNC' ? (
          <>
            <div>
              <label htmlFor="acc-server" className="flex items-center gap-1.5 text-xs font-medium text-cream">
                <span>{t('accounts.serverInputLabel')}</span>
                {isIdentityLocked ? (
                  <span className="inline-flex items-center gap-1 rounded bg-deck px-1.5 py-0.5 text-[10px] font-normal text-mist">
                    <Lock className="h-2.5 w-2.5" />
                    {t('accounts.locked')}
                  </span>
                ) : null}
              </label>
              <input
                id="acc-server"
                type="text"
                disabled={isIdentityLocked}
                {...register('mt5Server')}
                placeholder="ICMarketsSC-Demo"
                className="mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted disabled:cursor-not-allowed disabled:opacity-60"
              />
              {errors.mt5Server ? (
                <p className="mt-1 text-xs text-loss">{errors.mt5Server.message}</p>
              ) : null}
            </div>

            <div>
              <label htmlFor="acc-login" className="flex items-center gap-1.5 text-xs font-medium text-cream">
                <span>
                  {t('accounts.loginInputLabel')}
                  {mode === 'edit' && !isIdentityLocked
                    ? t('accounts.loginOptionalSuffix')
                    : ''}
                </span>
                {isIdentityLocked ? (
                  <span className="inline-flex items-center gap-1 rounded bg-deck px-1.5 py-0.5 text-[10px] font-normal text-mist">
                    <Lock className="h-2.5 w-2.5" />
                    {t('accounts.locked')}
                  </span>
                ) : null}
              </label>
              <input
                id="acc-login"
                type="text"
                disabled={isIdentityLocked}
                {...register('mt5Login')}
                placeholder={
                  mode === 'edit'
                    ? editingAccount?.mt5LoginMasked ?? t('accounts.unchanged')
                    : '51234567'
                }
                className="num mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream placeholder:text-slate-muted disabled:cursor-not-allowed disabled:opacity-60"
              />
              {isIdentityLocked ? (
                <p className="mt-1 text-[11px] text-slate-muted">
                  {t('accounts.lockedHint')}
                </p>
              ) : null}
              {errors.mt5Login ? (
                <p className="mt-1 text-xs text-loss">{errors.mt5Login.message}</p>
              ) : null}
            </div>
          </>
        ) : null}

        <div>
          <label htmlFor="acc-currency" className="block text-xs font-medium text-cream">
            {t('accounts.currencyLabel')}
          </label>
          <input
            id="acc-currency"
            type="text"
            maxLength={3}
            {...register('currency')}
            placeholder="USD"
            className="num mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm uppercase text-cream"
          />
          {errors.currency ? (
            <p className="mt-1 text-xs text-loss">{errors.currency.message}</p>
          ) : null}
        </div>

        <div>
          <label htmlFor="acc-timezone" className="block text-xs font-medium text-cream">
            {t('accounts.timezoneInputLabel')}
          </label>
          <input
            id="acc-timezone"
            type="text"
            list="iana-timezone-suggestions"
            {...register('timezone')}
            placeholder="Asia/Bangkok"
            className="mt-1 h-9 w-full rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream"
          />
          <datalist id="iana-timezone-suggestions">
            {COMMON_TIMEZONES.map((tz) => (
              <option key={tz} value={tz} />
            ))}
          </datalist>
          {errors.timezone ? (
            <p className="mt-1 text-xs text-loss">{errors.timezone.message}</p>
          ) : null}
        </div>

        {watchedSourceType === 'MANUAL' ? (
          <div className="sm:col-span-2">
            <label
              htmlFor="acc-initial-balance"
              className="block text-xs font-medium text-cream"
            >
              {t('accounts.initialBalanceLabel')}
            </label>
            <input
              id="acc-initial-balance"
              type="text"
              inputMode="decimal"
              {...register('initialBalance')}
              placeholder="0.0000"
              className="num mt-1 h-9 w-full max-w-xs rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream"
            />
            <p className="mt-1 text-[11px] text-slate-muted">
              {t('accounts.initialBalanceManualHint')}
            </p>
            {errors.initialBalance ? (
              <p className="mt-1 text-xs text-loss">{errors.initialBalance.message}</p>
            ) : null}
          </div>
        ) : mode === 'create' ? (
          <div className="sm:col-span-2">
            <p className="rounded-[6px] border border-hairline bg-abyss/50 px-3 py-2 text-[11px] text-mist">
              {t('accounts.mt5AutoBalanceNote')}
            </p>
          </div>
        ) : (
          <div className="sm:col-span-2">
            <button
              type="button"
              onClick={() => setShowAdvancedBaseline((prev) => !prev)}
              aria-expanded={isAdvancedExpanded}
              className="inline-flex items-center gap-1.5 text-xs font-medium text-mist transition-colors hover:text-cream"
            >
              {isAdvancedExpanded ? (
                <ChevronDown className="h-3.5 w-3.5" />
              ) : (
                <ChevronRight className="h-3.5 w-3.5" />
              )}
              <span>{t('accounts.advancedBaselineToggle')}</span>
            </button>

            {isAdvancedExpanded ? (
              <div className="mt-2 rounded-[8px] border border-hairline bg-abyss/40 p-3">
                <label
                  htmlFor="acc-initial-balance"
                  className="block text-xs font-medium text-cream"
                >
                  {t('accounts.initialBalanceLabel')}
                </label>
                <input
                  id="acc-initial-balance"
                  type="text"
                  inputMode="decimal"
                  {...register('initialBalance')}
                  placeholder="0.0000"
                  className="num mt-1 h-9 w-full max-w-xs rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream"
                />
                <p className="mt-1 text-[11px] text-slate-muted">
                  {t('accounts.initialBalanceMt5Hint')}
                </p>
                {errors.initialBalance ? (
                  <p className="mt-1 text-xs text-loss">{errors.initialBalance.message}</p>
                ) : null}
              </div>
            ) : null}
          </div>
        )}
      </div>

      <div className="flex items-center justify-end gap-2 border-t border-hairline pt-4">
        <button
          type="button"
          onClick={onCancel}
          className="h-9 rounded-[6px] border border-hairline-strong bg-deck px-4 text-xs font-medium text-mist hover:text-cream"
        >
          {t('accounts.backToList')}
        </button>
        <button
          type="submit"
          disabled={isSubmitting || isSaving}
          className="h-9 rounded-[6px] bg-harbor px-4 text-xs font-semibold text-on-solid transition-colors hover:bg-harbor-bright disabled:opacity-60"
        >
          {mode === 'create'
            ? isSaving
              ? t('common.creating')
              : t('accounts.createSubmit')
            : isSaving
              ? t('common.saving')
              : t('accounts.saveSubmit')}
        </button>
      </div>
    </form>
  );
}

interface AccountsModalProps {
  open: boolean;
  onClose: () => void;
}

export function AccountsModal({ open, onClose }: AccountsModalProps) {
  const { t } = usePreferences();
  const { showToast } = useToast();
  const queryClient = useQueryClient();
  const { accounts, setSelectedAccountId } = useAccount();
  const [mode, setMode] = useState<'list' | 'create' | 'edit'>('list');
  const [editingAccount, setEditingAccount] = useState<TradingAccount | null>(null);
  const [confirmArchiveId, setConfirmArchiveId] = useState<string | null>(null);
  const [formError, setFormError] = useState<string | null>(null);

  const connectionsQuery = useQuery({
    queryKey: ['mt5-connections'],
    queryFn: apiClient.mt5.listConnections,
    enabled: open,
  });

  const connections = useMemo(
    () => connectionsQuery.data ?? [],
    [connectionsQuery.data],
  );

  const createMutation = useMutation({
    mutationFn: apiClient.accounts.create,
    onSuccess: (created) => {
      void queryClient.invalidateQueries({ queryKey: ['accounts'] });
      void queryClient.invalidateQueries({ queryKey: ['mt5-connections'] });
      setSelectedAccountId(created.id);
      setFormError(null);
      setMode('list');
      showToast(t('accounts.createdToast'), 'success');
    },
    onError: (err) => {
      setFormError(
        err instanceof ApiRequestError
          ? err.message
          : t('accounts.createError'),
      );
    },
  });

  const updateMutation = useMutation({
    mutationFn: ({
      id,
      payload,
    }: {
      id: string;
      payload: Parameters<typeof apiClient.accounts.update>[1];
    }) => apiClient.accounts.update(id, payload),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['accounts'] });
      void queryClient.invalidateQueries({ queryKey: ['mt5-connections'] });
      void queryClient.invalidateQueries({ queryKey: ['analytics-summary'] });
      void queryClient.invalidateQueries({ queryKey: ['analytics-equity'] });
      setFormError(null);
      setEditingAccount(null);
      setMode('list');
      showToast(t('accounts.updatedToast'), 'success');
    },
    onError: (err) => {
      setFormError(
        err instanceof ApiRequestError
          ? err.message
          : t('accounts.updateError'),
      );
    },
  });

  const archiveMutation = useMutation({
    mutationFn: apiClient.accounts.archive,
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['accounts'] });
      void queryClient.invalidateQueries({ queryKey: ['mt5-connections'] });
      setConfirmArchiveId(null);
      setFormError(null);
      showToast(t('accounts.archivedToast'), 'info');
    },
    onError: (err) => {
      setFormError(
        err instanceof ApiRequestError
          ? err.message
          : t('accounts.archiveError'),
      );
    },
  });

  const editingConnection = editingAccount
    ? connections.find((c) => c.tradingAccountId === editingAccount.id)
    : undefined;
  const isEditIdentityLocked = editingAccount
    ? hasSyncedMt5Telemetry(editingAccount, editingConnection)
    : false;

  const handleSaveForm = async (values: AccountFormValues) => {
    setFormError(null);
    if (mode === 'create') {
      await createMutation.mutateAsync({
        accountName: values.accountName,
        brokerName: values.brokerName || undefined,
        sourceType: values.sourceType as SourceType,
        accountType: values.accountType as AccountType,
        mt5Server: values.sourceType === 'MT5_SYNC' ? values.mt5Server : undefined,
        mt5Login: values.sourceType === 'MT5_SYNC' ? values.mt5Login : undefined,
        currency: values.currency.toUpperCase(),
        timezone: values.timezone,
        initialBalance:
          values.sourceType === 'MT5_SYNC'
            ? '0.0000'
            : values.initialBalance || '0.0000',
      });
    } else if (mode === 'edit' && editingAccount) {
      await updateMutation.mutateAsync({
        id: editingAccount.id,
        payload: {
          accountName: values.accountName,
          brokerName: values.brokerName,
          accountType: values.accountType as AccountType,
          currency: values.currency.toUpperCase(),
          timezone: values.timezone,
          initialBalance: values.initialBalance || '0.0000',
          ...(isEditIdentityLocked
            ? {}
            : {
                mt5Server:
                  values.sourceType === 'MT5_SYNC' && values.mt5Server
                    ? values.mt5Server
                    : undefined,
                mt5Login:
                  values.sourceType === 'MT5_SYNC' && values.mt5Login
                    ? values.mt5Login
                    : undefined,
              }),
        },
      });
    }
  };

  const handleClose = () => {
    setMode('list');
    setEditingAccount(null);
    setConfirmArchiveId(null);
    setFormError(null);
    onClose();
  };

  return (
    <Modal
      open={open}
      onClose={handleClose}
      title={
        mode === 'list'
          ? t('accounts.modalListTitle')
          : mode === 'create'
            ? t('accounts.modalCreateTitle')
            : t('accounts.modalEditTitle', {
                name: editingAccount?.accountName ?? '',
              })
      }
      subtitle={
        mode === 'list' ? t('accounts.modalListSub') : t('accounts.modalFormSub')
      }
      size="xl"
    >
      {formError ? (
        <div className="mb-4">
          <ErrorBanner error={new Error(formError)} title={t('accounts.actionFailed')} />
        </div>
      ) : null}

      {mode === 'list' ? (
        <div className="space-y-4">
          <div className="flex items-center justify-between">
            <p className="text-xs text-mist">
              {accounts.length === 1
                ? t('accounts.countSingular', { count: accounts.length })
                : t('accounts.countPlural', { count: accounts.length })}
            </p>
            <button
              type="button"
              onClick={() => {
                setFormError(null);
                setEditingAccount(null);
                setMode('create');
              }}
              className="inline-flex h-9 items-center gap-1.5 rounded-[6px] bg-harbor px-3.5 text-xs font-semibold text-on-solid transition-colors hover:bg-harbor-bright"
            >
              <Plus className="h-3.5 w-3.5" />
              {t('accounts.addBtn')}
            </button>
          </div>

          {accounts.length === 0 ? (
            <div className="rounded-[8px] border border-dashed border-hairline-strong bg-abyss/50 px-6 py-10 text-center">
              <p className="text-sm font-medium text-cream">{t('accounts.emptyTitle')}</p>
              <p className="mt-1 text-xs text-mist">{t('accounts.emptyDesc')}</p>
            </div>
          ) : (
            <div className="divide-y divide-hairline overflow-hidden rounded-[8px] border border-hairline bg-abyss/50">
              {accounts.map((acc) => {
                const isArchived = acc.accountStatus === 'ARCHIVED';
                const confirming = confirmArchiveId === acc.id;

                return (
                  <div
                    key={acc.id}
                    className="flex flex-col gap-3 px-4 py-3.5 sm:flex-row sm:items-center sm:justify-between"
                  >
                    <div className="min-w-0">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-semibold text-cream">{acc.accountName}</span>
                        <StatusBadge
                          label={
                            acc.sourceType === 'MT5_SYNC'
                              ? t('accounts.mt5SyncBadge')
                              : t('common.manual')
                          }
                          tone="teal"
                        />
                        <StatusBadge
                          label={isArchived ? t('common.archived') : t('common.active')}
                          tone={isArchived ? 'neutral' : 'profit'}
                        />
                        {acc.accountMode ? (
                          <StatusBadge
                            label={
                              acc.accountMode === 'HEDGING'
                                ? t('common.hedging')
                                : t('common.netting')
                            }
                            tone="sky"
                          />
                        ) : null}
                      </div>

                      <div className="mt-1.5 flex flex-wrap gap-x-4 gap-y-1 text-xs text-mist">
                        {acc.mt5Server ? (
                          <span>
                            {t('accounts.serverLabel')}{' '}
                            <span className="text-cream">{acc.mt5Server}</span>
                          </span>
                        ) : null}
                        {acc.mt5LoginMasked ? (
                          <span>
                            {t('accounts.loginLabel')}{' '}
                            <span className="num text-cream">{acc.mt5LoginMasked}</span>
                          </span>
                        ) : null}
                        <span>
                          {t('accounts.timezoneLabel')}{' '}
                          <span className="text-cream">{acc.timezone}</span>
                        </span>
                        {acc.sourceType === 'MANUAL' ||
                        getDecimalSign(acc.initialBalance) !== 'zero' ? (
                          <span>
                            {t('accounts.initialLabel')}{' '}
                            <span className="num text-cream">
                              {formatMoney(acc.initialBalance, acc.currency)}
                            </span>
                          </span>
                        ) : null}
                        {acc.sourceType === 'MT5_SYNC' && acc.currentBalance !== null ? (
                          <span>
                            {t('accounts.mt5BalanceLabel')}{' '}
                            <span className="num text-cream">
                              {formatMoney(acc.currentBalance, acc.currency)}
                            </span>
                          </span>
                        ) : null}
                      </div>
                    </div>

                    <div className="flex shrink-0 items-center gap-2">
                      {confirming ? (
                        <>
                          <Button
                            variant="danger"
                            size="sm"
                            onClick={() => archiveMutation.mutate(acc.id)}
                            disabled={archiveMutation.isPending}
                          >
                            {archiveMutation.isPending
                              ? t('accounts.archiving')
                              : t('accounts.confirmArchive')}
                          </Button>
                          <button
                            type="button"
                            onClick={() => setConfirmArchiveId(null)}
                            className="h-8 rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs text-mist hover:text-cream"
                          >
                            {t('common.cancel')}
                          </button>
                        </>
                      ) : (
                        <>
                          <button
                            type="button"
                            onClick={() => {
                              setFormError(null);
                              setConfirmArchiveId(null);
                              setEditingAccount(acc);
                              setMode('edit');
                            }}
                            className="inline-flex h-8 items-center gap-1 rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs font-medium text-cream hover:bg-deck-hover"
                          >
                            <Pencil className="h-3.5 w-3.5" />
                            {t('accounts.editBtn')}
                          </button>
                          {!isArchived ? (
                            <button
                              type="button"
                              onClick={() => setConfirmArchiveId(acc.id)}
                              className="inline-flex h-8 items-center gap-1 rounded-[6px] border border-loss/40 bg-loss/10 px-2.5 text-xs font-medium text-loss hover:bg-loss/20"
                            >
                              <Archive className="h-3.5 w-3.5" />
                              {t('accounts.archiveBtn')}
                            </button>
                          ) : null}
                        </>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      ) : (
        <AccountFormView
          key={mode === 'edit' ? (editingAccount?.id ?? 'edit') : 'create'}
          mode={mode}
          editingAccount={editingAccount}
          isIdentityLocked={isEditIdentityLocked}
          isSaving={createMutation.isPending || updateMutation.isPending}
          onCancel={() => {
            setFormError(null);
            setEditingAccount(null);
            setMode('list');
          }}
          onSave={handleSaveForm}
        />
      )}
    </Modal>
  );
}
