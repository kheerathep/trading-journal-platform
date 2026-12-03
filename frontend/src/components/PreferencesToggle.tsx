import { Moon, Sun } from 'lucide-react';
import { usePreferences } from '../context/PreferencesContext';

interface PreferencesToggleProps {
  compact?: boolean;
}

export function PreferencesToggle({ compact = false }: PreferencesToggleProps) {
  const { theme, toggleTheme, language, setLanguage, t } = usePreferences();

  return (
    <div className="inline-flex items-center gap-1.5">
      {/* Language segmented switch (EN / ไทย) */}
      <div
        role="group"
        aria-label={t('prefs.languageLabel')}
        className="inline-flex h-8 items-center rounded-[6px] border border-hairline-strong bg-deck p-0.5 text-xs"
      >
        <button
          type="button"
          onClick={() => setLanguage('en')}
          aria-pressed={language === 'en'}
          className={`rounded-[4px] px-2 py-1 font-medium transition-colors ${
            language === 'en'
              ? 'bg-hull text-cream shadow-xs'
              : 'text-mist hover:text-cream'
          }`}
        >
          EN
        </button>
        <button
          type="button"
          onClick={() => setLanguage('th')}
          aria-pressed={language === 'th'}
          className={`rounded-[4px] px-2 py-1 font-medium transition-colors ${
            language === 'th'
              ? 'bg-hull text-cream shadow-xs'
              : 'text-mist hover:text-cream'
          }`}
        >
          ไทย
        </button>
      </div>

      {/* Theme toggle button (Dark / Light) */}
      <button
        type="button"
        onClick={toggleTheme}
        aria-label={
          theme === 'dark' ? t('prefs.switchToLight') : t('prefs.switchToDark')
        }
        title={
          theme === 'dark' ? t('prefs.switchToLight') : t('prefs.switchToDark')
        }
        className="inline-flex h-8 items-center gap-1.5 rounded-[6px] border border-hairline-strong bg-deck px-2.5 text-xs font-medium text-mist transition-colors hover:bg-deck-hover hover:text-cream"
      >
        {theme === 'dark' ? (
          <Sun className="h-3.5 w-3.5 text-amber-warn" />
        ) : (
          <Moon className="h-3.5 w-3.5 text-seafoam" />
        )}
        {!compact ? (
          <span className="hidden sm:inline">
            {theme === 'dark' ? t('prefs.themeLight') : t('prefs.themeDark')}
          </span>
        ) : null}
      </button>
    </div>
  );
}
