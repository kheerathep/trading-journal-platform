export type UserRole = 'USER' | 'ADMIN';
export type UserStatus = 'ACTIVE' | 'DISABLED';
export type AuthProviderType = 'LOCAL' | 'GOOGLE' | 'HYBRID';

export interface UserProfile {
  id: string;
  email: string;
  fullName: string;
  role: UserRole;
  status: UserStatus;
  authProvider: AuthProviderType;
  totpEnabled: boolean;
  createdAt: string;
}

export interface AuthResponse {
  accessToken: string | null;
  tokenType: string | null;
  expiresInSeconds: number | null;
  user: UserProfile | null;
  mfaRequired: boolean;
  mfaChallengeToken: string | null;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface RegisterRequest {
  email: string;
  password: string;
  fullName: string;
}

export interface VerifyTwoFactorLoginRequest {
  mfaChallengeToken: string;
  code: string;
}

export interface TwoFactorSetupResponse {
  setupToken: string;
  manualEntryKey: string;
  otpAuthUri: string;
  issuer: string;
}

export interface EnableTwoFactorRequest {
  setupToken: string;
  code: string;
}

export interface DisableTwoFactorRequest {
  code: string;
}

export interface ForgotPasswordRequest {
  email: string;
}

export interface ForgotPasswordResponse {
  message: string;
  devResetToken: string | null;
  devResetUrl: string | null;
}

export interface ResetPasswordRequest {
  token: string;
  newPassword: string;
}

export interface GoogleAuthRequest {
  idToken: string;
}
