import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import {
  AlertTriangle,
  KeyRound,
  RefreshCw,
  ShieldOff,
  SlidersHorizontal,
} from 'lucide-react';
import { useAccount } from '../context/AccountContext';
import { usePreferences } from '../context/PreferencesContext';
import { useToast } from '../context/ToastContext';
import { apiClient } from '../lib/apiClient';
import { formatMoney, formatUtcTimestamp } from '../lib/formatters';
import type { TranslationKey } from '../lib/i18n';
import { isValidPositiveInteger } from '../lib/validation';
import { AccountsModal } from '../components/AccountsModal';
import { TokenRevealModal } from '../components/TokenRevealModal';
import { Button } from '../components/ui/Button';
import { Modal } from '../components/ui/Modal';
import {
  EmptyState,
  ErrorBanner,
  LoadingState,
  StatusBadge,
} from '../components/ui/States';
import { ApiRequestError } from '../types/api';
import type { ConnectionStatus, Mt5ConnectionTokenResponse } from '../types/mt5';

interface CreateConnectionFormValues {
  initialImportDays: string;
}

const CONNECTION_STATUS_KEYS: Record<ConnectionStatus, TranslationKey> = {
  CONNECTED: 'connections.status.CONNECTED',
  DISCONNECTED: 'connections.status.DISCONNECTED',
  PENDING: 'connections.status.PENDING',
  ERROR: 'connections.status.ERROR',
  REVOKED: 'connections.status.REVOKED',
};

function connectionBadgeTone(status: ConnectionStatus) {
  switch (status) {
    case 'CONNECTED':
      return 'profit' as const;
    case 'PENDING':
      return 'sky' as const;
    case 'ERROR':
      return 'amber' as const;
    case 'REVOKED':
      return 'loss' as const;
    default:
      return 'neutral' as const;
  }
}

interface CreateConnectionDialogProps {
  accountId: string | null;
  accountName: string;
  isSubmittingRequest: boolean;
  onClose: () => void;
  onCreate: (payload: { tradingAccountId: string; initialImportDays: number }) => Promise<void>;
}

function CreateConnectionDialog({
  accountId,
  accountName,
  isSubmittingRequest,
  onClose,
  onCreate,
}: CreateConnectionDialogProps) {
  const { t } = usePreferences();

  const createConnectionSchema = useMemo(
    () =>
      z.object({
        initialImportDays: z
          .string()
          .trim()
          .refine(
            (val) => isValidPositiveInteger(val, 1, 3650),
            t('connections.importDaysError'),
          ),
      }),
    [t],
  );

  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<CreateConnectionFormValues>({
    resolver: zodResolver(createConnectionSchema),
    defaultValues: { initialImportDays: '90' },
  });

  const handleFormSubmit = async (values: CreateConnectionFormValues) => {
    if (!accountId) return;
    await onCreate({
      tradingAccountId: accountId,
      initialImportDays: Number.parseInt(values.initialImportDays.trim(), 10),
    });
  };

  return (
    <Modal
      open={Boolean(accountId)}
      onClose={onClose}
      title={t('connections.createDialogTitle')}
      subtitle={t('connections.createDialogSub', { account: accountName })}
      size="md"
    >
      <form onSubmit={handleSubmit(handleFormSubmit)} className="space-y-4" noValidate>
        <div>
          <label
            htmlFor="import-days-input"
            className="block text-xs font-medium text-cream"
          >
            {t('connections.importDaysLabel')}
          </label>
          <input
            id="import-days-input"
            type="text"
            inputMode="numeric"
            {...register('initialImportDays')}
            className="num mt-1.5 h-9 w-full max-w-[180px] rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm text-cream"
          />
          {errors.initialImportDays ? (
            <p className="mt-1 text-xs text-loss">{errors.initialImportDays.message}</p>
          ) : null}
        </div>

        <div className="flex justify-end gap-2 border-t border-hairline pt-4">
          <Button variant="secondary" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button
            type="submit"
            variant="primary"
            disabled={isSubmitting || isSubmittingRequest}
          >
            {isSubmittingRequest
              ? t('connections.generating')
              : t('connections.generateSubmit')}
          </Button>
        </div>
      </form>
    </Modal>
  );
}

export function ConnectionsPage() {
  const queryClient = useQueryClient();
  const { t, intlLocale } = usePreferences();
  const { showToast } = useToast();
  const {
    accounts,
    activeAccounts,
    isLoading: accountsLoading,
    isError: accountsError,
    error: accountsErrorObj,
    refetch: refetchAccounts,
  } = useAccount();

  const [accountsModalOpen, setAccountsModalOpen] = useState(false);
  const [createTargetAccountId, setCreateTargetAccountId] = useState<string | null>(null);
  const [revealedToken, setRevealedToken] = useState<Mt5ConnectionTokenResponse | null>(
    null,
  );
  const [confirmAction, setConfirmAction] = useState<{
    type: 'rotate' | 'revoke';
    integrationId: string;
    accountName: string;
  } | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  const connectionsQuery = useQuery({
    queryKey: ['mt5-connections'],
    queryFn: apiClient.mt5.listConnections,
    refetchInterval: 30_000,
  });

  const createMutation = useMutation({
    gcTime: 0,
    mutationFn: apiClient.mt5.createConnection,
    onSuccess: (tokenResponse) => {
      setActionError(null);
      setCreateTargetAccountId(null);
      setRevealedToken(tokenResponse);
      void queryClient.invalidateQueries({ queryKey: ['mt5-connections'] });
    },
    onError: (err) => {
      setActionError(
        err instanceof ApiRequestError
          ? err.message
          : t('connections.createError'),
      );
    },
  });

  const rotateMutation = useMutation({
    gcTime: 0,
    mutationFn: apiClient.mt5.rotateToken,
    onSuccess: (tokenResponse) => {
      setActionError(null);
      setConfirmAction(null);
      setRevealedToken(tokenResponse);
      showToast(t('connections.rotatedToast'));
      void queryClient.invalidateQueries({ queryKey: ['mt5-connections'] });
    },
    onError: (err) => {
      setConfirmAction(null);
      setActionError(
        err instanceof ApiRequestError
          ? err.message
          : t('connections.rotateError'),
      );
    },
  });

  const revokeMutation = useMutation({
    mutationFn: apiClient.mt5.revokeToken,
    onSuccess: () => {
      setActionError(null);
      setConfirmAction(null);
      showToast(t('connections.revokedToast'), 'info');
      void queryClient.invalidateQueries({ queryKey: ['mt5-connections'] });
    },
    onError: (err) => {
      setConfirmAction(null);
      setActionError(
        err instanceof ApiRequestError
          ? err.message
          : t('connections.revokeError'),
      );
    },
  });

  const connections = useMemo(() => connectionsQuery.data ?? [], [connectionsQuery.data]);
  const connectedAccountIds = useMemo(
    () => new Set(connections.map((c) => c.tradingAccountId)),
    [connections],
  );
  const unconnectedMt5Accounts = useMemo(
    () =>
      activeAccounts.filter(
        (acc) => acc.sourceType === 'MT5_SYNC' && !connectedAccountIds.has(acc.id),
      ),
    [activeAccounts, connectedAccountIds],
  );

  const createTargetAccount = activeAccounts.find(
    (acc) => acc.id === createTargetAccountId,
  );

  const handleCloseRevealedToken = () => {
    setRevealedToken(null);
    createMutation.reset();
    rotateMutation.reset();
  };

  if (connectionsQuery.isLoading || accountsLoading) {
    return <LoadingState message={t('connections.loading')} />;
  }

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight text-cream">
            {t('connections.title')}
          </h1>
          <p className="mt-1 text-sm text-mist">{t('connections.subtitle')}</p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <Button
            variant="secondary"
            disabled={accountsError}
            onClick={() => setAccountsModalOpen(true)}
          >
            <SlidersHorizontal className="h-3.5 w-3.5 text-seafoam" />
            {t('connections.manageAccounts', { count: accounts.length })}
          </Button>
        </div>
      </div>

      {actionError ? (
        <ErrorBanner
          error={new Error(actionError)}
          title={t('connections.actionFailed')}
          onRetry={() => setActionError(null)}
        />
      ) : null}

      {accountsError ? (
        <ErrorBanner
          error={accountsErrorObj}
          title={t('common.couldNotLoadAccounts')}
          onRetry={refetchAccounts}
        />
      ) : null}

      {connectionsQuery.isError ? (
        <ErrorBanner
          error={connectionsQuery.error}
          title={t('connections.errorLoad')}
          onRetry={() => void connectionsQuery.refetch()}
        />
      ) : (
        <>
          {/* Accounts awaiting initial EA token */}
          {!accountsError && unconnectedMt5Accounts.length > 0 ? (
            <section className="surface-card border-harbor/45 p-5">
              <h2 className="text-sm font-semibold text-cream">
                {t('connections.readyHeading')}
              </h2>
              <p className="mt-1 text-xs text-mist">{t('connections.readyDesc')}</p>
              <div className="mt-4 divide-y divide-hairline overflow-hidden rounded-[8px] border border-hairline bg-abyss/50">
                {unconnectedMt5Accounts.map((acc) => (
                  <div
                    key={acc.id}
                    className="flex flex-col gap-3 px-4 py-3 sm:flex-row sm:items-center sm:justify-between"
                  >
                    <div>
                      <p className="text-sm font-semibold text-cream">{acc.accountName}</p>
                      <p className="mt-0.5 text-xs text-mist">
                        {acc.mt5Server ?? t('connections.serverUnset')} —{' '}
                        <span className="num">
                          {acc.mt5LoginMasked ?? t('connections.loginUnset')}
                        </span>
                      </p>
                    </div>
                    <Button
                      variant="primary"
                      size="sm"
                      onClick={() => {
                        setActionError(null);
                        setCreateTargetAccountId(acc.id);
                      }}
                    >
                      <KeyRound className="h-3.5 w-3.5" />
                      {t('connections.generateBtn')}
                    </Button>
                  </div>
                ))}
              </div>
            </section>
          ) : null}

          {/* Existing Connections */}
          {connections.length === 0 ? (
            accountsError ? null : (
              <EmptyState
                title={t('connections.emptyTitle')}
                description={
                  accounts.length === 0
                    ? t('connections.emptyNoAccounts')
                    : t('connections.emptyHasAccounts')
                }
                action={
                  accounts.length === 0 ? (
                    <Button
                      variant="primary"
                      onClick={() => setAccountsModalOpen(true)}
                    >
                      {t('connections.addAccountBtn')}
                    </Button>
                  ) : undefined
                }
              />
            )
          ) : (
            <section className="space-y-4">
              {connections.map((conn) => {
                const isRevoked = conn.connectionStatus === 'REVOKED';
                const linkedAccount = accounts.find(
                  (acc) => acc.id === conn.tradingAccountId,
                );
                return (
                  <article
                    key={conn.id}
                    className="surface-card overflow-hidden"
                  >
                    <div className="flex flex-col gap-4 border-b border-hairline px-5 py-4 lg:flex-row lg:items-center lg:justify-between">
                      <div>
                        <div className="flex flex-wrap items-center gap-2.5">
                          <h2 className="text-base font-semibold text-cream">
                            {conn.accountName}
                          </h2>
                          <StatusBadge
                            label={t(CONNECTION_STATUS_KEYS[conn.connectionStatus])}
                            tone={connectionBadgeTone(conn.connectionStatus)}
                          />
                          <StatusBadge
                            label={
                              conn.accountMode
                                ? conn.accountMode === 'HEDGING'
                                  ? t('common.hedging')
                                  : t('common.netting')
                                : t('common.modePendingEa')
                            }
                            tone={conn.accountMode ? 'teal' : 'neutral'}
                          />
                        </div>
                        <p className="mt-1 text-xs text-mist">
                          {conn.mt5Server ?? t('connections.serverUnset')} —{' '}
                          {t('connections.loginLabel')}{' '}
                          <span className="num text-cream">
                            {conn.mt5LoginMasked ?? '—'}
                          </span>
                        </p>
                      </div>

                      <div className="flex flex-wrap items-center gap-2">
                        <Button
                          variant="secondary"
                          size="sm"
                          onClick={() =>
                            setConfirmAction({
                              type: 'rotate',
                              integrationId: conn.id,
                              accountName: conn.accountName,
                            })
                          }
                        >
                          <RefreshCw className="h-3.5 w-3.5 text-seafoam" />
                          {t('connections.rotateBtn')}
                        </Button>
                        <Button
                          variant="dangerOutline"
                          size="sm"
                          disabled={isRevoked}
                          onClick={() =>
                            setConfirmAction({
                              type: 'revoke',
                              integrationId: conn.id,
                              accountName: conn.accountName,
                            })
                          }
                        >
                          <ShieldOff className="h-3.5 w-3.5" />
                          {isRevoked
                            ? t('connections.revoked')
                            : t('connections.revokeBtn')}
                        </Button>
                      </div>
                    </div>

                    {/* Telemetry Strip */}
                    <dl className="grid grid-cols-2 gap-4 px-5 py-4 text-xs sm:grid-cols-3 lg:grid-cols-6">
                      <div>
                        <dt className="text-slate-muted">
                          {t('connections.tokenPrefix')}
                        </dt>
                        <dd className="num mt-1 font-medium text-cream">
                          {conn.tokenPrefix}••••
                        </dd>
                      </div>
                      <div>
                        <dt className="text-slate-muted">
                          {t('connections.mt5BalanceEquity')}
                        </dt>
                        <dd className="num mt-1 text-cream">
                          {linkedAccount?.currentBalance !== null &&
                          linkedAccount?.currentBalance !== undefined ? (
                            <>
                              {formatMoney(
                                linkedAccount.currentBalance,
                                linkedAccount.currency,
                              )}{' '}
                              <span className="text-slate-muted">/</span>{' '}
                              {formatMoney(
                                linkedAccount.currentEquity,
                                linkedAccount.currency,
                              )}
                            </>
                          ) : (
                            '—'
                          )}
                        </dd>
                      </div>
                      <div>
                        <dt className="text-slate-muted">
                          {t('connections.lastHeartbeat')}
                        </dt>
                        <dd className="num mt-1 text-cream">
                          {formatUtcTimestamp(conn.lastHeartbeatAtUtc, 'UTC', intlLocale)}
                        </dd>
                      </div>
                      <div>
                        <dt className="text-slate-muted">
                          {t('connections.lastDealSync')}
                        </dt>
                        <dd className="num mt-1 text-cream">
                          {formatUtcTimestamp(
                            conn.lastSuccessfulSyncAtUtc,
                            'UTC',
                            intlLocale,
                          )}
                        </dd>
                      </div>
                      <div>
                        <dt className="text-slate-muted">
                          {t('connections.eaVersionWindow')}
                        </dt>
                        <dd className="num mt-1 text-cream">
                          {conn.eaVersion ?? t('connections.awaitingEa')} (
                          {t('connections.daysShort', { days: conn.initialImportDays })})
                        </dd>
                      </div>
                      <div>
                        <dt className="text-slate-muted">
                          {t('connections.lastSyncedTicket')}
                        </dt>
                        <dd className="num mt-1 text-cream">
                          {conn.lastSyncedDealTicket ? `#${conn.lastSyncedDealTicket}` : '—'}
                        </dd>
                      </div>
                    </dl>

                    {conn.lastErrorCode || conn.lastErrorMessage ? (
                      <div className="flex items-start gap-2.5 border-t border-amber-warn/30 bg-amber-warn/10 px-5 py-3 text-xs">
                        <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-warn" />
                        <div>
                          <span className="num font-semibold text-amber-warn">
                            {conn.lastErrorCode ?? 'SYNC_NOTICE'}
                          </span>
                          {conn.lastErrorMessage ? (
                            <p className="mt-0.5 text-cream">{conn.lastErrorMessage}</p>
                          ) : null}
                        </div>
                      </div>
                    ) : null}
                  </article>
                );
              })}
            </section>
          )}
        </>
      )}

      {/* Accounts Management Modal */}
      <AccountsModal
        open={accountsModalOpen}
        onClose={() => setAccountsModalOpen(false)}
      />

      {/* Create Connection Dialog */}
      {createTargetAccountId ? (
        <CreateConnectionDialog
          key={createTargetAccountId}
          accountId={createTargetAccountId}
          accountName={
            createTargetAccount?.accountName ?? t('tradeDetail.fallbackAccount')
          }
          isSubmittingRequest={createMutation.isPending}
          onClose={() => setCreateTargetAccountId(null)}
          onCreate={async (payload) => {
            await createMutation.mutateAsync(payload);
          }}
        />
      ) : null}

      {/* Confirm Rotate / Revoke Dialog */}
      <Modal
        open={Boolean(confirmAction)}
        onClose={() => setConfirmAction(null)}
        title={
          confirmAction?.type === 'rotate'
            ? t('connections.rotateTitle')
            : t('connections.revokeTitle')
        }
        subtitle={confirmAction?.accountName}
        size="md"
      >
        <div className="space-y-4">
          <p className="text-sm leading-relaxed text-mist">
            {confirmAction?.type === 'rotate'
              ? t('connections.rotateBody')
              : t('connections.revokeBody')}
          </p>
          <div className="flex justify-end gap-2 border-t border-hairline pt-4">
            <Button variant="secondary" onClick={() => setConfirmAction(null)}>
              {t('common.cancel')}
            </Button>
            <Button
              variant={confirmAction?.type === 'revoke' ? 'danger' : 'primary'}
              disabled={rotateMutation.isPending || revokeMutation.isPending}
              onClick={() => {
                if (!confirmAction) return;
                if (confirmAction.type === 'rotate') {
                  rotateMutation.mutate(confirmAction.integrationId);
                } else {
                  revokeMutation.mutate(confirmAction.integrationId);
                }
              }}
            >
              {confirmAction?.type === 'rotate'
                ? rotateMutation.isPending
                  ? t('connections.rotating')
                  : t('connections.rotateBtn')
                : revokeMutation.isPending
                  ? t('connections.revoking')
                  : t('connections.revokeBtn')}
            </Button>
          </div>
        </div>
      </Modal>

      {/* One-Time Token Reveal Modal */}
      <TokenRevealModal
        tokenData={revealedToken}
        onClose={handleCloseRevealedToken}
      />
    </div>
  );
}
