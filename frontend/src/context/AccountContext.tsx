import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiClient } from '../lib/apiClient';
import type { TradingAccount } from '../types/account';
import { useAuth } from './AuthContext';

const SELECTED_ACCOUNT_KEY = 'meridian_ledger_account_id_v1';

interface AccountContextValue {
  accounts: TradingAccount[];
  activeAccounts: TradingAccount[];
  selectedAccountId: string | null;
  selectedAccount: TradingAccount | null;
  setSelectedAccountId: (accountId: string | null) => void;
  isLoading: boolean;
  isError: boolean;
  error: Error | null;
  refetch: () => void;
}

const AccountContext = createContext<AccountContextValue | null>(null);

export function AccountProvider({ children }: { children: ReactNode }) {
  const { isAuthenticated, isLoading: authLoading } = useAuth();
  const [selectedAccountId, setSelectedAccountIdState] = useState<string | null>(() => {
    try {
      return window.localStorage.getItem(SELECTED_ACCOUNT_KEY);
    } catch {
      return null;
    }
  });

  const accountsQuery = useQuery({
    queryKey: ['accounts'],
    queryFn: apiClient.accounts.list,
    enabled: isAuthenticated,
    refetchInterval: 30_000,
  });

  const accounts = useMemo(() => accountsQuery.data ?? [], [accountsQuery.data]);
  const activeAccounts = useMemo(
    () => accounts.filter((acc) => acc.accountStatus === 'ACTIVE'),
    [accounts],
  );

  const setSelectedAccountId = useCallback((accountId: string | null) => {
    setSelectedAccountIdState(accountId);
    try {
      if (accountId) {
        window.localStorage.setItem(SELECTED_ACCOUNT_KEY, accountId);
      } else {
        window.localStorage.removeItem(SELECTED_ACCOUNT_KEY);
      }
    } catch {
      // Ignore storage access errors
    }
  }, []);

  useEffect(() => {
    if (authLoading) {
      return;
    }
    if (!isAuthenticated) {
      setSelectedAccountId(null);
      return;
    }
    // Never overwrite or clear persisted account selection when accountsQuery fails
    if (accountsQuery.isLoading || accountsQuery.isError || !accountsQuery.isSuccess) {
      return;
    }

    const currentStillExists = accounts.some((acc) => acc.id === selectedAccountId);
    if (!currentStillExists) {
      const nextDefault = activeAccounts[0]?.id ?? accounts[0]?.id ?? null;
      setSelectedAccountId(nextDefault);
    }
  }, [
    authLoading,
    isAuthenticated,
    accountsQuery.isLoading,
    accountsQuery.isError,
    accountsQuery.isSuccess,
    accounts,
    activeAccounts,
    selectedAccountId,
    setSelectedAccountId,
  ]);

  const selectedAccount = useMemo(
    () => accounts.find((acc) => acc.id === selectedAccountId) ?? null,
    [accounts, selectedAccountId],
  );

  const value = useMemo<AccountContextValue>(
    () => ({
      accounts,
      activeAccounts,
      selectedAccountId: selectedAccount?.id ?? null,
      selectedAccount,
      setSelectedAccountId,
      isLoading: accountsQuery.isLoading,
      isError: accountsQuery.isError,
      error: accountsQuery.error,
      refetch: () => {
        void accountsQuery.refetch();
      },
    }),
    [
      accounts,
      activeAccounts,
      selectedAccount,
      setSelectedAccountId,
      accountsQuery,
    ],
  );

  return (
    <AccountContext.Provider value={value}>{children}</AccountContext.Provider>
  );
}

// eslint-disable-next-line react-refresh/only-export-components
export function useAccount(): AccountContextValue {
  const ctx = useContext(AccountContext);
  if (!ctx) {
    throw new Error('useAccount must be used inside AccountProvider');
  }
  return ctx;
}
