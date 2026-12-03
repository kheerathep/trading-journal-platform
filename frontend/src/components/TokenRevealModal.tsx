import { useState } from 'react';
import { Check, Copy, ShieldAlert } from 'lucide-react';
import { usePreferences } from '../context/PreferencesContext';
import { Modal } from './ui/Modal';
import type { Mt5ConnectionTokenResponse } from '../types/mt5';

interface TokenRevealModalProps {
  tokenData: Mt5ConnectionTokenResponse | null;
  onClose: () => void;
}

export function TokenRevealModal({ tokenData, onClose }: TokenRevealModalProps) {
  const { t } = usePreferences();
  const [copied, setCopied] = useState(false);

  if (!tokenData) return null;

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(tokenData.integrationToken);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2500);
    } catch {
      // Fallback: user can still copy directly from the read-only field
    }
  };

  return (
    <Modal
      open={Boolean(tokenData)}
      onClose={onClose}
      closeOnBackdropClick={false}
      closeOnEscape={false}
      showCloseButton={false}
      title={t('tokenReveal.title')}
      subtitle={t('tokenReveal.subtitle', {
        account: tokenData.connection.accountName,
        login: tokenData.connection.mt5LoginMasked ?? t('tokenReveal.fallbackLogin'),
      })}
      size="md"
    >
      <div className="space-y-4">
        <div
          role="alert"
          className="flex items-start gap-2.5 rounded-[8px] border border-amber-warn/45 bg-amber-warn/12 px-3.5 py-3 text-xs leading-relaxed text-cream"
        >
          <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0 text-amber-warn" />
          <p>
            {t('tokenReveal.warningBefore')}{' '}
            <code className="num rounded bg-abyss px-1 py-0.5 text-seafoam">
              InpIntegrationToken
            </code>
            {t('tokenReveal.warningAfter')}
          </p>
        </div>

        <div>
          <label
            htmlFor="revealed-ea-token"
            className="block text-xs font-medium text-mist"
          >
            {t('tokenReveal.fieldLabel')}
          </label>
          <div className="mt-1.5 flex gap-2">
            <input
              id="revealed-ea-token"
              type="text"
              readOnly
              value={tokenData.integrationToken}
              onFocus={(e) => e.currentTarget.select()}
              className="num h-10 min-w-0 flex-1 rounded-[6px] border border-harbor/60 bg-abyss px-3 text-xs text-seafoam"
            />
            <button
              type="button"
              onClick={() => void handleCopy()}
              className="inline-flex h-10 shrink-0 items-center gap-1.5 rounded-[6px] bg-harbor px-3.5 text-xs font-semibold text-on-solid transition-colors hover:bg-harbor-bright"
            >
              {copied ? (
                <>
                  <Check className="h-3.5 w-3.5" />
                  {t('common.copied')}
                </>
              ) : (
                <>
                  <Copy className="h-3.5 w-3.5" />
                  {t('tokenReveal.copyBtn')}
                </>
              )}
            </button>
          </div>
        </div>

        <dl className="grid grid-cols-2 gap-3 rounded-[8px] border border-hairline bg-abyss/55 p-3.5 text-xs">
          <div>
            <dt className="text-slate-muted">{t('tokenReveal.prefixLabel')}</dt>
            <dd className="num mt-0.5 font-medium text-cream">
              {tokenData.connection.tokenPrefix}••••
            </dd>
          </div>
          <div>
            <dt className="text-slate-muted">{t('tokenReveal.windowLabel')}</dt>
            <dd className="num mt-0.5 font-medium text-cream">
              {t('tokenReveal.daysCount', {
                days: tokenData.connection.initialImportDays,
              })}
            </dd>
          </div>
        </dl>

        <div className="flex justify-end border-t border-hairline pt-4">
          <button
            type="button"
            onClick={onClose}
            className="inline-flex h-9 items-center rounded-[6px] border border-hairline-strong bg-deck px-4 text-xs font-semibold text-cream transition-colors hover:bg-deck-hover"
          >
            {t('tokenReveal.savedConfirm')}
          </button>
        </div>
      </div>
    </Modal>
  );
}
