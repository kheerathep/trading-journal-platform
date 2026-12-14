import { Suspense, useRef, useState } from 'react';
import { Link, NavLink, Outlet } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import {
  AlertCircle,
  ArrowLeftRight,
  CalendarDays,
  Database,
  KeyRound,
  LayoutDashboard,
  Link2,
  LogOut,
  Menu,
  RefreshCw,
  ShieldAlert,
  X,
} from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { useAccount } from '../context/AccountContext';
import { usePreferences } from '../context/PreferencesContext';
import { useFocusTrap } from '../hooks/useFocusTrap';
import { apiClient } from '../lib/apiClient';
import { PreferencesToggle } from './PreferencesToggle';
import { PageFallbackSkeleton } from './ui/Skeleton';
import { StatusBadge } from './ui/States';

function BrandMark() {
  const { t } = usePreferences();

  return (
    <div className="flex items-center gap-2.5">
      <svg
        width="26"
        height="26"
        viewBox="0 0 26 26"
        fill="none"
        aria-hidden="true"
        className="shrink-0"
      >
        <rect
          x="1"
          y="1"
          width="24"
          height="24"
          rx="5"
          fill="var(--color-deck)"
          stroke="var(--color-harbor)"
          strokeWidth="1.5"
        />
        <path
          d="M6.5 17.5L10.5 12.5L14 15L19.5 8.5"
          stroke="var(--color-seafoam)"
          strokeWidth="2"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
        <circle cx="19.5" cy="8.5" r="2" fill="var(--color-profit)" />
      </svg>
      <div>
        <span className="block text-[15px] font-semibold tracking-tight text-cream">
          Meridian Ledger
        </span>
        <span className="block text-xs text-slate-muted">
          {t('brand.subtitle')}
        </span>
      </div>
    </div>
  );
}

export function AppShell() {
  const { user, logout } = useAuth();
  const { t } = usePreferences();
  const {
    accounts,
    selectedAccountId,
    selectedAccount,
    setSelectedAccountId,
    isLoading: accountsLoading,
    isError: accountsError,
    refetch: refetchAccounts,
  } = useAccount();
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const openMenuButtonRef = useRef<HTMLButtonElement | null>(null);
  const closeMenuButtonRef = useRef<HTMLButtonElement | null>(null);
  const mobileDrawerRef = useRef<HTMLDivElement | null>(null);

  useFocusTrap({
    open: mobileMenuOpen,
    containerRef: mobileDrawerRef,
    onEscape: () => setMobileMenuOpen(false),
    initialFocusRef: closeMenuButtonRef,
    returnFocusRef: openMenuButtonRef,
  });

  const openAlertsQuery = useQuery({
    queryKey: ['risk-alerts', selectedAccountId, 'OPEN'],
    queryFn: () =>
      apiClient.risk.listAlerts({
        accountId: selectedAccountId ?? undefined,
        status: 'OPEN',
      }),
    enabled: Boolean(selectedAccountId),
    staleTime: 30_000,
  });

  const openAlertCount = openAlertsQuery.data?.length ?? 0;

  const navItems = [
    { to: '/', label: t('nav.overview'), icon: LayoutDashboard, end: true },
    { to: '/calendar', label: t('nav.calendar'), icon: CalendarDays, end: false },
    {
      to: '/intelligence',
      label: t('nav.intelligence'),
      icon: Database,
      end: false,
    },
    { to: '/trades', label: t('nav.trades'), icon: ArrowLeftRight, end: false },
    { to: '/connections', label: t('nav.connections'), icon: Link2, end: false },
    {
      to: '/risk',
      label: t('nav.risk'),
      icon: ShieldAlert,
      end: false,
      badge: openAlertCount > 0 ? openAlertCount : undefined,
    },
    { to: '/security', label: t('nav.security'), icon: KeyRound, end: false },
  ];

  const renderNavLinks = (onNavigate?: () => void) => (
    <nav className="mt-6 flex flex-col gap-1" aria-label={t('nav.mainAria')}>
      {navItems.map((item) => {
        const Icon = item.icon;
        return (
          <NavLink
            key={item.to}
            to={item.to}
            end={item.end}
            onClick={onNavigate}
            className={({ isActive }) =>
              `flex items-center justify-between rounded-[6px] px-3 py-2.5 text-sm font-medium transition-colors ${
                isActive
                  ? 'bg-harbor/20 text-cream ring-1 ring-inset ring-harbor/45'
                  : 'text-mist hover:bg-deck/70 hover:text-cream'
              }`
            }
          >
            <span className="flex items-center gap-2.5">
              <Icon className="h-4 w-4 shrink-0 text-seafoam/85" />
              <span>{item.label}</span>
            </span>
            {item.badge !== undefined ? (
              <span className="num rounded-[4px] bg-loss/20 px-1.5 py-0.5 text-[11px] font-semibold text-loss">
                {item.badge}
              </span>
            ) : null}
          </NavLink>
        );
      })}
    </nav>
  );

  return (
    <div className="flex min-h-screen bg-abyss text-cream">
      {/* Keyboard skip-to-content link */}
      <a
        href="#main-content"
        className="sr-only focus:not-sr-only focus:fixed focus:top-3 focus:left-3 focus:z-50 focus:rounded-[6px] focus:bg-harbor focus:px-3.5 focus:py-2 focus:text-xs focus:font-semibold focus:text-on-solid focus:shadow-lg"
      >
        {t('nav.skipToContent')}
      </a>

      {/* Sticky full-height desktop navigation rail */}
      <aside className="sticky top-0 hidden h-screen w-60 shrink-0 flex-col justify-between overflow-y-auto border-r border-hairline bg-hull px-4 py-5 lg:flex">
        <div>
          <Link to="/" className="block px-1">
            <BrandMark />
          </Link>
          {renderNavLinks()}
        </div>

        <div className="border-t border-hairline pt-4">
          <div className="px-2">
            <p className="truncate text-sm font-medium text-cream">
              {user?.fullName}
            </p>
            <p className="truncate text-xs text-slate-muted">{user?.email}</p>
          </div>
          <button
            type="button"
            onClick={logout}
            className="mt-3 flex w-full items-center gap-2 rounded-[6px] px-2.5 py-2 text-sm text-mist transition-colors hover:bg-deck hover:text-cream"
          >
            <LogOut className="h-4 w-4" />
            <span>{t('nav.signOut')}</span>
          </button>
        </div>
      </aside>

      {/* Mobile navigation drawer with accessible focus trap */}
      {mobileMenuOpen ? (
        <div
          className="fixed inset-0 z-40 flex lg:hidden"
          role="dialog"
          aria-modal="true"
          aria-label={t('nav.menuDialog')}
        >
          <div
            className="fixed inset-0 bg-scrim/65 backdrop-blur-[2px]"
            onClick={() => setMobileMenuOpen(false)}
          />
          <div
            ref={mobileDrawerRef}
            tabIndex={-1}
            className="relative z-10 flex w-64 max-w-[82vw] flex-col justify-between overflow-y-auto border-r border-hairline bg-hull px-4 py-5 shadow-2xl focus:outline-none"
          >
            <div>
              <div className="flex items-center justify-between px-1">
                <BrandMark />
                <button
                  ref={closeMenuButtonRef}
                  type="button"
                  onClick={() => setMobileMenuOpen(false)}
                  aria-label={t('nav.closeMenu')}
                  className="rounded-[6px] p-1.5 text-mist hover:bg-deck hover:text-cream"
                >
                  <X className="h-5 w-5" />
                </button>
              </div>
              {renderNavLinks(() => setMobileMenuOpen(false))}
            </div>
            <div className="border-t border-hairline pt-4">
              <div className="px-2">
                <p className="truncate text-sm font-medium text-cream">
                  {user?.fullName}
                </p>
                <p className="truncate text-xs text-slate-muted">{user?.email}</p>
              </div>
              <button
                type="button"
                onClick={logout}
                className="mt-3 flex w-full items-center gap-2 rounded-[6px] px-2.5 py-2 text-sm text-mist transition-colors hover:bg-deck hover:text-cream"
              >
                <LogOut className="h-4 w-4" />
                <span>{t('nav.signOut')}</span>
              </button>
            </div>
          </div>
        </div>
      ) : null}

      {/* Main workspace column */}
      <div className="flex min-w-0 flex-1 flex-col">
        <header className="sticky top-0 z-20 flex h-16 shrink-0 items-center justify-between gap-3 border-b border-hairline bg-abyss/92 px-4 backdrop-blur-sm sm:px-6 lg:px-8">
          <div className="flex min-w-0 items-center gap-3">
            <button
              ref={openMenuButtonRef}
              type="button"
              onClick={() => setMobileMenuOpen(true)}
              aria-label={t('nav.openMenu')}
              aria-expanded={mobileMenuOpen}
              className="rounded-[6px] border border-hairline bg-hull p-2 text-mist hover:bg-deck hover:text-cream lg:hidden"
            >
              <Menu className="h-4 w-4" />
            </button>

            <div className="flex min-w-0 items-center gap-2.5">
              <label htmlFor="active-account-select" className="sr-only">
                {t('shell.activeAccountAria')}
              </label>
              {accountsLoading ? (
                <span className="text-sm text-slate-muted">
                  {t('shell.loadingAccounts')}
                </span>
              ) : accountsError ? (
                <div className="flex items-center gap-2 rounded-[6px] border border-loss/40 bg-loss/10 px-2.5 py-1 text-xs text-cream">
                  <AlertCircle className="h-3.5 w-3.5 shrink-0 text-loss" />
                  <span>{t('shell.accountsUnavailable')}</span>
                  <button
                    type="button"
                    onClick={refetchAccounts}
                    className="inline-flex items-center gap-1 rounded border border-hairline-strong bg-deck px-2 py-0.5 text-[11px] font-medium text-cream hover:bg-deck-hover"
                  >
                    <RefreshCw className="h-3 w-3" />
                    {t('common.retry')}
                  </button>
                </div>
              ) : accounts.length > 0 ? (
                <>
                  <select
                    id="active-account-select"
                    value={selectedAccountId ?? ''}
                    onChange={(e) => setSelectedAccountId(e.target.value || null)}
                    className="h-9 max-w-[180px] rounded-[6px] border border-hairline-strong bg-deck px-3 text-sm font-medium text-cream transition-colors hover:border-harbor sm:max-w-[260px] xl:max-w-[300px]"
                  >
                    {accounts.map((acc) => (
                      <option key={acc.id} value={acc.id} className="bg-hull text-cream">
                        {acc.accountName}
                        {acc.mt5LoginMasked ? ` (${acc.mt5LoginMasked})` : ''}
                        {acc.accountStatus === 'ARCHIVED'
                          ? ` ${t('shell.archivedSuffix')}`
                          : ''}
                      </option>
                    ))}
                  </select>

                  {selectedAccount ? (
                    <div className="hidden items-center gap-2 xl:flex">
                      <StatusBadge
                        label={
                          selectedAccount.accountMode
                            ? selectedAccount.accountMode === 'HEDGING'
                              ? t('common.hedging')
                              : t('common.netting')
                            : t('common.modePendingEa')
                        }
                        tone={selectedAccount.accountMode ? 'teal' : 'neutral'}
                      />
                      <span className="num text-xs text-slate-muted">
                        {selectedAccount.currency}
                      </span>
                      <span className="text-xs text-slate-muted">
                        {selectedAccount.timezone}
                      </span>
                    </div>
                  ) : null}
                </>
              ) : (
                <Link
                  to="/connections"
                  className="inline-flex h-9 items-center rounded-[6px] border border-harbor/60 bg-harbor/15 px-3 text-sm font-medium text-seafoam transition-colors hover:bg-harbor/25"
                >
                  {t('shell.createFirstAccount')}
                </Link>
              )}
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-2">
            {openAlertCount > 0 ? (
              <Link
                to="/risk"
                className="inline-flex h-8 items-center gap-1.5 rounded-[6px] border border-loss/40 bg-loss/12 px-2.5 text-xs font-medium text-loss transition-colors hover:bg-loss/20"
              >
                <ShieldAlert className="h-3.5 w-3.5" />
                <span className="hidden sm:inline">
                  {openAlertCount === 1
                    ? t('shell.openAlertSingular', { count: openAlertCount })
                    : t('shell.openAlertPlural', { count: openAlertCount })}
                </span>
                <span className="num sm:hidden">{openAlertCount}</span>
              </Link>
            ) : null}

            <PreferencesToggle />
          </div>
        </header>

        <main
          id="main-content"
          tabIndex={-1}
          className="mx-auto w-full max-w-[1380px] flex-1 px-4 py-6 focus:outline-none sm:px-6 lg:px-8"
        >
          <Suspense fallback={<PageFallbackSkeleton />}>
            <Outlet />
          </Suspense>
        </main>
      </div>
    </div>
  );
}
