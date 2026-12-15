import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { Calendar, ChevronLeft, ChevronRight } from 'lucide-react';
import { usePreferences } from '../../context/PreferencesContext';
import {
  buildMondayFirstCalendarWeeks,
  getTodayDateKeyInTimezone,
  shiftDateKey,
} from '../../lib/calendarGrid';
import { formatDateKeyForDisplay } from '../../lib/formatters';
import type { TranslationKey } from '../../lib/i18n';

const WEEKDAY_HEADER_KEYS: readonly TranslationKey[] = [
  'intelligence.day.1',
  'intelligence.day.2',
  'intelligence.day.3',
  'intelligence.day.4',
  'intelligence.day.5',
  'intelligence.day.6',
  'intelligence.day.7',
];

function parseDateKeyParts(
  dateKey: string,
): { year: number; month: number; day: number } | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateKey);
  if (!match) return null;
  const year = Number.parseInt(match[1]!, 10);
  const month = Number.parseInt(match[2]!, 10);
  const day = Number.parseInt(match[3]!, 10);
  if (month < 1 || month > 12 || day < 1 || day > 31) return null;
  return { year, month, day };
}

export interface DatePickerProps {
  id: string;
  value: string;
  onChange: (nextDateKey: string) => void;
  rangeStart?: string;
  rangeEnd?: string;
  className?: string;
}

export function DatePicker({
  id,
  value,
  onChange,
  rangeStart,
  rangeEnd,
  className = '',
}: DatePickerProps) {
  const { t, intlLocale } = usePreferences();
  const dialogId = useId();
  const containerRef = useRef<HTMLDivElement | null>(null);
  const triggerRef = useRef<HTMLButtonElement | null>(null);
  const dayButtonRefs = useRef<Record<string, HTMLButtonElement | null>>({});

  const utcTodayKey = useMemo(() => getTodayDateKeyInTimezone('UTC'), []);

  const initialPeriod = useMemo(() => {
    const parsed = parseDateKeyParts(value) ?? parseDateKeyParts(utcTodayKey);
    return parsed
      ? { year: parsed.year, month: parsed.month }
      : { year: 2026, month: 1 };
  }, [value, utcTodayKey]);

  const [open, setOpen] = useState(false);
  const [alignRight, setAlignRight] = useState(false);
  const [viewPeriod, setViewPeriod] = useState(initialPeriod);
  const [focusedDateKey, setFocusedDateKey] = useState(value || utcTodayKey);
  const focusGridRequestedRef = useRef(false);

  const monthNames = useMemo(() => {
    const fmt = new Intl.DateTimeFormat(intlLocale, {
      month: 'long',
      timeZone: 'UTC',
    });
    return Array.from({ length: 12 }, (_, idx) =>
      fmt.format(new Date(Date.UTC(2026, idx, 15, 12, 0, 0))),
    );
  }, [intlLocale]);

  const yearOptions = useMemo(() => {
    const currentYear = parseDateKeyParts(utcTodayKey)?.year ?? 2026;
    const minYear = Math.min(2020, viewPeriod.year);
    const maxYear = Math.max(currentYear + 1, viewPeriod.year);
    const years: number[] = [];
    for (let y = minYear; y <= maxYear; y++) {
      years.push(y);
    }
    return years;
  }, [utcTodayKey, viewPeriod.year]);

  const weeks = useMemo(
    () =>
      buildMondayFirstCalendarWeeks(
        viewPeriod.year,
        viewPeriod.month,
        [],
        utcTodayKey,
      ),
    [viewPeriod.year, viewPeriod.month, utcTodayKey],
  );

  const flatDayCells = useMemo(
    () =>
      weeks.flatMap((week) =>
        week.days.map((cell, colIndex) => ({ cell, colIndex })),
      ),
    [weeks],
  );

  const activeGridFocusKey = useMemo(() => {
    if (flatDayCells.some((item) => item.cell.dateKey === focusedDateKey)) {
      return focusedDateKey;
    }
    const firstInMonth = flatDayCells.find((item) => item.cell.inCurrentMonth);
    return firstInMonth?.cell.dateKey ?? flatDayCells[0]?.cell.dateKey ?? focusedDateKey;
  }, [flatDayCells, focusedDateKey]);

  // Close on outside click or Escape key
  useEffect(() => {
    if (!open) return;

    const handlePointerDown = (event: MouseEvent) => {
      if (
        containerRef.current &&
        !containerRef.current.contains(event.target as Node)
      ) {
        setOpen(false);
      }
    };

    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault();
        setOpen(false);
        triggerRef.current?.focus();
      }
    };

    document.addEventListener('mousedown', handlePointerDown);
    document.addEventListener('keydown', handleKeyDown);
    return () => {
      document.removeEventListener('mousedown', handlePointerDown);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [open]);

  useEffect(() => {
    if (!open || !focusGridRequestedRef.current) return;
    focusGridRequestedRef.current = false;
    dayButtonRefs.current[focusedDateKey]?.focus();
  }, [open, focusedDateKey]);

  const openPopover = (focusGrid = false) => {
    const targetKey = value || utcTodayKey;
    const parsed = parseDateKeyParts(targetKey);
    if (parsed) {
      setViewPeriod({ year: parsed.year, month: parsed.month });
    }
    setFocusedDateKey(targetKey);
    focusGridRequestedRef.current = focusGrid;

    if (triggerRef.current && typeof window !== 'undefined') {
      const rect = triggerRef.current.getBoundingClientRect();
      const popoverWidth = 280;
      const overflowsRight = rect.left + popoverWidth > window.innerWidth - 12;
      const fitsLeftAlignedFromRight = rect.right - popoverWidth >= 12;
      setAlignRight(overflowsRight && fitsLeftAlignedFromRight);
    }

    setOpen(true);
  };

  const togglePopover = () => {
    if (open) {
      setOpen(false);
    } else {
      openPopover(false);
    }
  };

  const selectDate = (dateKey: string) => {
    onChange(dateKey);
    setOpen(false);
    triggerRef.current?.focus();
  };

  const shiftMonth = (delta: number) => {
    setViewPeriod((prev) => {
      const date = new Date(Date.UTC(prev.year, prev.month - 1 + delta, 15));
      return {
        year: date.getUTCFullYear(),
        month: date.getUTCMonth() + 1,
      };
    });
  };

  const moveFocusToDate = (nextKey: string) => {
    const parsed = parseDateKeyParts(nextKey);
    if (parsed) {
      setViewPeriod({ year: parsed.year, month: parsed.month });
    }
    focusGridRequestedRef.current = true;
    setFocusedDateKey(nextKey);
  };

  const handleDayKeyDown = (
    event: React.KeyboardEvent<HTMLButtonElement>,
    dateKey: string,
    colIndex: number,
  ) => {
    switch (event.key) {
      case 'ArrowLeft':
        event.preventDefault();
        moveFocusToDate(shiftDateKey(dateKey, -1));
        break;
      case 'ArrowRight':
        event.preventDefault();
        moveFocusToDate(shiftDateKey(dateKey, 1));
        break;
      case 'ArrowUp':
        event.preventDefault();
        moveFocusToDate(shiftDateKey(dateKey, -7));
        break;
      case 'ArrowDown':
        event.preventDefault();
        moveFocusToDate(shiftDateKey(dateKey, 7));
        break;
      case 'Home':
        event.preventDefault();
        moveFocusToDate(shiftDateKey(dateKey, -colIndex));
        break;
      case 'End':
        event.preventDefault();
        moveFocusToDate(shiftDateKey(dateKey, 6 - colIndex));
        break;
      default:
        break;
    }
  };

  const displayLabel = value
    ? formatDateKeyForDisplay(value, intlLocale)
    : t('datePicker.placeholder');

  const hasRange =
    Boolean(rangeStart && rangeEnd) && (rangeStart as string) <= (rangeEnd as string);

  return (
    <div ref={containerRef} className={`relative ${className}`}>
      <button
        ref={triggerRef}
        id={id}
        type="button"
        aria-haspopup="dialog"
        aria-expanded={open}
        aria-controls={open ? dialogId : undefined}
        onClick={togglePopover}
        onKeyDown={(e) => {
          if (!open && e.key === 'ArrowDown') {
            e.preventDefault();
            openPopover(true);
          }
        }}
        className={`mt-1 flex h-9 w-full items-center justify-between gap-2 rounded-[6px] border px-2.5 text-left text-xs transition-colors ${
          open
            ? 'border-seafoam bg-deck text-cream'
            : 'border-hairline-strong bg-deck hover:bg-deck-hover'
        } ${value ? 'num font-medium text-cream' : 'text-slate-muted'}`}
      >
        <span className="truncate">{displayLabel}</span>
        <Calendar
          aria-hidden="true"
          className="h-3.5 w-3.5 shrink-0 text-mist"
        />
      </button>

      {open ? (
        <div
          id={dialogId}
          role="dialog"
          aria-modal="false"
          aria-label={t('datePicker.openCalendar')}
          className={`surface-card absolute top-full z-40 mt-1.5 w-[280px] p-3 shadow-xl ${
            alignRight ? 'right-0' : 'left-0'
          }`}
        >
          {/* Month / Year Controls */}
          <div className="flex items-center justify-between gap-1.5 border-b border-hairline pb-2.5">
            <button
              type="button"
              onClick={() => shiftMonth(-1)}
              aria-label={t('datePicker.prevMonth')}
              className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-[5px] border border-hairline-strong bg-deck text-mist transition-colors hover:bg-deck-hover hover:text-cream"
            >
              <ChevronLeft className="h-3.5 w-3.5" />
            </button>

            <div className="flex min-w-0 items-center gap-1">
              <select
                aria-label={t('datePicker.monthSelectAria')}
                value={viewPeriod.month}
                onChange={(e) =>
                  setViewPeriod((prev) => ({
                    ...prev,
                    month: Number.parseInt(e.target.value, 10),
                  }))
                }
                className="h-7 min-w-0 rounded-[5px] border border-hairline bg-deck px-1.5 text-xs font-semibold text-cream hover:bg-deck-hover"
              >
                {monthNames.map((name, idx) => (
                  <option key={idx + 1} value={idx + 1}>
                    {name}
                  </option>
                ))}
              </select>

              <select
                aria-label={t('datePicker.yearSelectAria')}
                value={viewPeriod.year}
                onChange={(e) =>
                  setViewPeriod((prev) => ({
                    ...prev,
                    year: Number.parseInt(e.target.value, 10),
                  }))
                }
                className="num h-7 rounded-[5px] border border-hairline bg-deck px-1.5 text-xs font-semibold text-cream hover:bg-deck-hover"
              >
                {yearOptions.map((y) => (
                  <option key={y} value={y}>
                    {y}
                  </option>
                ))}
              </select>
            </div>

            <button
              type="button"
              onClick={() => shiftMonth(1)}
              aria-label={t('datePicker.nextMonth')}
              className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-[5px] border border-hairline-strong bg-deck text-mist transition-colors hover:bg-deck-hover hover:text-cream"
            >
              <ChevronRight className="h-3.5 w-3.5" />
            </button>
          </div>

          {/* Weekday Headers (Monday-first) */}
          <div className="mt-2.5 grid grid-cols-7 gap-1 text-center">
            {WEEKDAY_HEADER_KEYS.map((key) => (
              <span
                key={key}
                className="py-1 text-[11px] font-semibold text-slate-muted"
              >
                {t(key)}
              </span>
            ))}
          </div>

          {/* Day Grid */}
          <div
            role="grid"
            className="mt-1 grid grid-cols-7 gap-1"
          >
            {flatDayCells.map(({ cell, colIndex }) => {
              const isSelected = cell.dateKey === value;
              const isInRange =
                hasRange &&
                !isSelected &&
                cell.dateKey >= (rangeStart as string) &&
                cell.dateKey <= (rangeEnd as string);
              const isFocusable = cell.dateKey === activeGridFocusKey;

              return (
                <button
                  key={cell.dateKey}
                  ref={(el) => {
                    dayButtonRefs.current[cell.dateKey] = el;
                  }}
                  type="button"
                  tabIndex={isFocusable ? 0 : -1}
                  aria-pressed={isSelected}
                  aria-current={cell.isToday ? 'date' : undefined}
                  onClick={() => selectDate(cell.dateKey)}
                  onKeyDown={(e) => handleDayKeyDown(e, cell.dateKey, colIndex)}
                  className={`num flex h-8 w-full items-center justify-center rounded-[5px] text-xs transition-colors ${
                    isSelected
                      ? 'bg-harbor font-semibold text-on-solid shadow-xs'
                      : isInRange
                        ? 'bg-harbor/20 font-medium text-cream hover:bg-harbor/30'
                        : cell.inCurrentMonth
                          ? 'text-cream hover:bg-deck-hover'
                          : 'text-slate-muted/70 hover:bg-deck/70 hover:text-mist'
                  } ${cell.isToday && !isSelected ? 'ring-1 ring-inset ring-seafoam/65' : ''}`}
                >
                  {Number.parseInt(cell.dayNumberLabel, 10)}
                </button>
              );
            })}
          </div>

          {/* Footer: Today (UTC) + Clear */}
          <div className="mt-2.5 flex items-center justify-between border-t border-hairline pt-2.5">
            <button
              type="button"
              onClick={() => selectDate(utcTodayKey)}
              className="rounded-[5px] px-2 py-1 text-xs font-medium text-seafoam transition-colors hover:bg-deck-hover hover:text-cream"
            >
              {t('datePicker.todayUtc')}
            </button>
            <button
              type="button"
              disabled={!value}
              onClick={() => selectDate('')}
              className="rounded-[5px] px-2 py-1 text-xs font-medium text-mist transition-colors hover:bg-deck-hover hover:text-cream disabled:cursor-not-allowed disabled:opacity-40"
            >
              {t('datePicker.clear')}
            </button>
          </div>
        </div>
      ) : null}
    </div>
  );
}
