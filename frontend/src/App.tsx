import { lazy, Suspense } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { PreferencesProvider } from './context/PreferencesContext';
import { ToastProvider } from './context/ToastContext';
import { AuthProvider } from './context/AuthContext';
import { AccountProvider } from './context/AccountContext';
import { ProtectedRoute } from './components/ProtectedRoute';
import { AppShell } from './components/AppShell';
import { PageFallbackSkeleton } from './components/ui/Skeleton';
import { LoginPage } from './pages/LoginPage';
import { RegisterPage } from './pages/RegisterPage';
import { ApiRequestError } from './types/api';

// Route-level code splitting: keeps Recharts (400KB+) and QRCode out of the initial auth bundle
const ForgotPasswordPage = lazy(() =>
  import('./pages/ForgotPasswordPage').then((m) => ({
    default: m.ForgotPasswordPage,
  })),
);
const ResetPasswordPage = lazy(() =>
  import('./pages/ResetPasswordPage').then((m) => ({
    default: m.ResetPasswordPage,
  })),
);
const DashboardPage = lazy(() =>
  import('./pages/DashboardPage').then((m) => ({ default: m.DashboardPage })),
);
const CalendarPage = lazy(() =>
  import('./pages/CalendarPage').then((m) => ({ default: m.CalendarPage })),
);
const DataIntelligencePage = lazy(() =>
  import('./pages/DataIntelligencePage').then((m) => ({
    default: m.DataIntelligencePage,
  })),
);
const TradesPage = lazy(() =>
  import('./pages/TradesPage').then((m) => ({ default: m.TradesPage })),
);
const TradeDetailPage = lazy(() =>
  import('./pages/TradeDetailPage').then((m) => ({ default: m.TradeDetailPage })),
);
const ConnectionsPage = lazy(() =>
  import('./pages/ConnectionsPage').then((m) => ({ default: m.ConnectionsPage })),
);
const RiskMonitorPage = lazy(() =>
  import('./pages/RiskMonitorPage').then((m) => ({ default: m.RiskMonitorPage })),
);
const SecurityPage = lazy(() =>
  import('./pages/SecurityPage').then((m) => ({ default: m.SecurityPage })),
);

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 20_000,
      refetchOnWindowFocus: false,
      retry: (failureCount, error) => {
        if (error instanceof ApiRequestError && error.status >= 400 && error.status < 500) {
          return false;
        }
        return failureCount < 1;
      },
    },
  },
});

export function App() {
  return (
    <PreferencesProvider>
      <ToastProvider>
        <QueryClientProvider client={queryClient}>
          <BrowserRouter>
            <AuthProvider>
              <AccountProvider>
                <Suspense
                  fallback={
                    <div className="mx-auto max-w-[1380px] px-4 py-10 sm:px-6 lg:px-8">
                      <PageFallbackSkeleton />
                    </div>
                  }
                >
                  <Routes>
                    <Route path="/login" element={<LoginPage />} />
                    <Route path="/register" element={<RegisterPage />} />
                    <Route path="/forgot-password" element={<ForgotPasswordPage />} />
                    <Route path="/reset-password" element={<ResetPasswordPage />} />

                    <Route element={<ProtectedRoute />}>
                      <Route element={<AppShell />}>
                        <Route index element={<DashboardPage />} />
                        <Route path="/calendar" element={<CalendarPage />} />
                        <Route
                          path="/intelligence"
                          element={<DataIntelligencePage />}
                        />
                        <Route path="/trades" element={<TradesPage />} />
                        <Route path="/trades/:tradeId" element={<TradeDetailPage />} />
                        <Route path="/connections" element={<ConnectionsPage />} />
                        <Route path="/risk" element={<RiskMonitorPage />} />
                        <Route path="/security" element={<SecurityPage />} />
                      </Route>
                    </Route>

                    <Route path="*" element={<Navigate to="/" replace />} />
                  </Routes>
                </Suspense>
              </AccountProvider>
            </AuthProvider>
          </BrowserRouter>
        </QueryClientProvider>
      </ToastProvider>
    </PreferencesProvider>
  );
}

export default App;
