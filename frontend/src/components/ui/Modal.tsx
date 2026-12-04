import { useId, useRef, type ReactNode } from 'react';
import { X } from 'lucide-react';
import { usePreferences } from '../../context/PreferencesContext';
import { useFocusTrap } from '../../hooks/useFocusTrap';

interface ModalProps {
  open: boolean;
  onClose: () => void;
  title: string;
  subtitle?: string;
  size?: 'md' | 'lg' | 'xl';
  closeOnBackdropClick?: boolean;
  closeOnEscape?: boolean;
  showCloseButton?: boolean;
  children: ReactNode;
}

const WIDTH_CLASS: Record<NonNullable<ModalProps['size']>, string> = {
  md: 'max-w-lg',
  lg: 'max-w-2xl',
  xl: 'max-w-4xl',
};

export function Modal({
  open,
  onClose,
  title,
  subtitle,
  size = 'lg',
  closeOnBackdropClick = true,
  closeOnEscape = true,
  showCloseButton = true,
  children,
}: ModalProps) {
  const { t } = usePreferences();
  const titleId = useId();
  const panelRef = useRef<HTMLDivElement | null>(null);

  useFocusTrap({
    open,
    containerRef: panelRef,
    onEscape: onClose,
    closeOnEscape,
  });

  if (!open) return null;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-scrim/70 p-4 backdrop-blur-[2px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={(e) => {
        if (closeOnBackdropClick && e.target === e.currentTarget) {
          onClose();
        }
      }}
    >
      <div
        ref={panelRef}
        tabIndex={-1}
        className={`flex max-h-[90vh] w-full flex-col overflow-hidden rounded-[10px] border border-hairline-strong bg-hull shadow-xl focus:outline-none ${WIDTH_CLASS[size]}`}
      >
        <div className="flex items-start justify-between gap-4 border-b border-hairline px-6 py-4">
          <div>
            <h2 id={titleId} className="text-lg font-semibold text-cream">
              {title}
            </h2>
            {subtitle ? (
              <p className="mt-0.5 text-sm text-mist">{subtitle}</p>
            ) : null}
          </div>
          {showCloseButton ? (
            <button
              type="button"
              onClick={onClose}
              aria-label={t('common.closeDialog')}
              className="rounded-[6px] p-1.5 text-mist transition-colors hover:bg-deck hover:text-cream"
            >
              <X className="h-5 w-5" />
            </button>
          ) : null}
        </div>
        <div className="overflow-y-auto px-6 py-5">{children}</div>
      </div>
    </div>
  );
}
