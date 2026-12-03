/**
 * Shared password policy matching backend PasswordPolicy.REGEX 1:1.
 */
export const STRONG_PASSWORD_REGEX =
  /^(?=.*[a-z])(?=.*[A-Z])(?=.*\d)(?=.*[^A-Za-z0-9\s])\S{8,128}$/;

export interface PasswordRuleCheck {
  id: 'length' | 'uppercase' | 'lowercase' | 'number' | 'special' | 'noSpaces';
  label: string;
  passed: boolean;
}

export interface PasswordEvaluation {
  checks: PasswordRuleCheck[];
  allPassed: boolean;
  strengthLevel: 0 | 1 | 2 | 3 | 4;
  strengthLabel: 'Empty' | 'Weak' | 'Fair' | 'Good' | 'Strong';
}

export function evaluatePassword(password: string): PasswordEvaluation {
  const checks: PasswordRuleCheck[] = [
    {
      id: 'length',
      label: 'At least 8 characters (8–128)',
      passed: password.length >= 8 && password.length <= 128,
    },
    {
      id: 'uppercase',
      label: 'At least 1 uppercase letter (A–Z)',
      passed: /[A-Z]/.test(password),
    },
    {
      id: 'lowercase',
      label: 'At least 1 lowercase letter (a–z)',
      passed: /[a-z]/.test(password),
    },
    {
      id: 'number',
      label: 'At least 1 number (0–9)',
      passed: /\d/.test(password),
    },
    {
      id: 'special',
      label: 'At least 1 special character (!@#$%^&*)',
      passed: /[^A-Za-z0-9\s]/.test(password),
    },
    {
      id: 'noSpaces',
      label: 'No spaces',
      passed: password.length > 0 && !/\s/.test(password),
    },
  ];

  const allPassed = checks.every((c) => c.passed);
  if (password.length === 0) {
    return { checks, allPassed: false, strengthLevel: 0, strengthLabel: 'Empty' };
  }

  const corePassedCount = checks.filter((c) => c.id !== 'noSpaces' && c.passed).length;
  let strengthLevel: 1 | 2 | 3 | 4 = 1;
  let strengthLabel: 'Weak' | 'Fair' | 'Good' | 'Strong' = 'Weak';

  if (allPassed && password.length >= 12) {
    strengthLevel = 4;
    strengthLabel = 'Strong';
  } else if (allPassed) {
    strengthLevel = 3;
    strengthLabel = 'Good';
  } else if (corePassedCount >= 3) {
    strengthLevel = 2;
    strengthLabel = 'Fair';
  }

  return { checks, allPassed, strengthLevel, strengthLabel };
}
