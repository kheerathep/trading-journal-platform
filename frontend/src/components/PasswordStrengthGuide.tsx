import { Check, Circle } from 'lucide-react';
import { usePreferences } from '../context/PreferencesContext';
import { evaluatePassword, type PasswordRuleCheck } from '../lib/passwordPolicy';
import type { TranslationKey } from '../lib/i18n';

interface PasswordStrengthGuideProps {
  password: string;
}

const BAR_COLORS: Record<0 | 1 | 2 | 3 | 4, string> = {
  0: 'bg-deck',
  1: 'bg-loss',
  2: 'bg-amber-warn',
  3: 'bg-harbor-bright',
  4: 'bg-profit',
};

const LABEL_COLORS: Record<0 | 1 | 2 | 3 | 4, string> = {
  0: 'text-slate-muted',
  1: 'text-loss',
  2: 'text-amber-warn',
  3: 'text-seafoam',
  4: 'text-profit',
};

const STRENGTH_KEYS: Record<0 | 1 | 2 | 3 | 4, TranslationKey> = {
  0: 'password.strength.empty',
  1: 'password.strength.weak',
  2: 'password.strength.fair',
  3: 'password.strength.good',
  4: 'password.strength.strong',
};

const RULE_KEYS: Record<PasswordRuleCheck['id'], TranslationKey> = {
  length: 'password.rule.length',
  uppercase: 'password.rule.uppercase',
  lowercase: 'password.rule.lowercase',
  number: 'password.rule.number',
  special: 'password.rule.special',
  noSpaces: 'password.rule.noSpaces',
};

export function PasswordStrengthGuide({ password }: PasswordStrengthGuideProps) {
  const { t } = usePreferences();
  const evaluation = evaluatePassword(password);

  return (
    <div className="mt-2.5 rounded-[8px] border border-hairline bg-hull/85 p-3">
      <div className="flex items-center justify-between text-xs">
        <span className="text-mist">{t('password.requirements')}</span>
        {evaluation.strengthLevel > 0 ? (
          <span className={`font-medium ${LABEL_COLORS[evaluation.strengthLevel]}`}>
            {t(STRENGTH_KEYS[evaluation.strengthLevel])}
          </span>
        ) : (
          <span className="text-slate-muted">{t('password.enterPrompt')}</span>
        )}
      </div>

      {/* 4-segment strength bar */}
      <div className="mt-2 grid grid-cols-4 gap-1.5" aria-hidden="true">
        {[1, 2, 3, 4].map((segment) => (
          <span
            key={segment}
            className={`h-1.5 rounded-full transition-colors ${
              evaluation.strengthLevel >= segment
                ? BAR_COLORS[evaluation.strengthLevel]
                : 'bg-deck'
            }`}
          />
        ))}
      </div>

      {/* Live checklist */}
      <ul className="mt-2.5 space-y-1.5 text-xs">
        {evaluation.checks.map((rule) => (
          <li
            key={rule.id}
            className={`flex items-center gap-2 transition-colors ${
              rule.passed ? 'text-profit' : 'text-mist'
            }`}
          >
            {rule.passed ? (
              <Check className="h-3.5 w-3.5 shrink-0 text-profit" />
            ) : (
              <Circle className="h-3 w-3 shrink-0 text-slate-muted/70" />
            )}
            <span>{t(RULE_KEYS[rule.id])}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}
