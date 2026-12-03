import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { useQueryClient } from '@tanstack/react-query';
import {
  apiClient,
  getStoredAccessToken,
  setStoredAccessToken,
  setUnauthorizedHandler,
} from '../lib/apiClient';
import type {
  AuthResponse,
  LoginRequest,
  RegisterRequest,
  UserProfile,
  VerifyTwoFactorLoginRequest,
} from '../types/auth';

export interface AuthStepResult {
  mfaRequired: boolean;
  mfaChallengeToken?: string;
}

interface AuthContextValue {
  user: UserProfile | null;
  isAuthenticated: boolean;
  isLoading: boolean;
  login: (payload: LoginRequest) => Promise<AuthStepResult>;
  verifyTwoFactorLogin: (payload: VerifyTwoFactorLoginRequest) => Promise<void>;
  loginWithGoogle: (idToken: string) => Promise<AuthStepResult>;
  register: (payload: RegisterRequest) => Promise<void>;
  updateUserProfile: (profile: UserProfile) => void;
  logout: () => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [user, setUser] = useState<UserProfile | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(() =>
    Boolean(getStoredAccessToken()),
  );

  const logout = useCallback(() => {
    setStoredAccessToken(null);
    setUser(null);
    queryClient.clear();
  }, [queryClient]);

  useEffect(() => {
    setUnauthorizedHandler(logout);
    return () => setUnauthorizedHandler(null);
  }, [logout]);

  useEffect(() => {
    const token = getStoredAccessToken();
    if (!token) {
      setIsLoading(false);
      return;
    }

    let cancelled = false;
    apiClient.auth
      .me()
      .then((profile) => {
        if (!cancelled) {
          setUser(profile);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setStoredAccessToken(null);
          setUser(null);
        }
      })
      .finally(() => {
        if (!cancelled) {
          setIsLoading(false);
        }
      });

    return () => {
      cancelled = true;
    };
  }, []);

  const applyAuthResponse = useCallback(
    (response: AuthResponse): AuthStepResult => {
      if (response.mfaRequired && response.mfaChallengeToken) {
        return {
          mfaRequired: true,
          mfaChallengeToken: response.mfaChallengeToken,
        };
      }
      if (!response.accessToken || !response.user) {
        throw new Error('Authentication response was incomplete.');
      }
      queryClient.clear();
      setStoredAccessToken(response.accessToken);
      setUser(response.user);
      return { mfaRequired: false };
    },
    [queryClient],
  );

  const login = useCallback(
    async (payload: LoginRequest): Promise<AuthStepResult> => {
      const response = await apiClient.auth.login(payload);
      return applyAuthResponse(response);
    },
    [applyAuthResponse],
  );

  const verifyTwoFactorLogin = useCallback(
    async (payload: VerifyTwoFactorLoginRequest): Promise<void> => {
      const response = await apiClient.auth.verifyTwoFactorLogin(payload);
      applyAuthResponse(response);
    },
    [applyAuthResponse],
  );

  const loginWithGoogle = useCallback(
    async (idToken: string): Promise<AuthStepResult> => {
      const response = await apiClient.auth.googleAuth({ idToken });
      return applyAuthResponse(response);
    },
    [applyAuthResponse],
  );

  const register = useCallback(
    async (payload: RegisterRequest): Promise<void> => {
      const response = await apiClient.auth.register(payload);
      applyAuthResponse(response);
    },
    [applyAuthResponse],
  );

  const updateUserProfile = useCallback((profile: UserProfile) => {
    setUser(profile);
  }, []);

  const value = useMemo<AuthContextValue>(
    () => ({
      user,
      isAuthenticated: Boolean(user),
      isLoading,
      login,
      verifyTwoFactorLogin,
      loginWithGoogle,
      register,
      updateUserProfile,
      logout,
    }),
    [
      user,
      isLoading,
      login,
      verifyTwoFactorLogin,
      loginWithGoogle,
      register,
      updateUserProfile,
      logout,
    ],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

// eslint-disable-next-line react-refresh/only-export-components
export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside AuthProvider');
  }
  return ctx;
}
