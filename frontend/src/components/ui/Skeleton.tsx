import { usePreferences } from '../../context/PreferencesContext';

export function SkeletonBlock({ className = '' }: { className?: string }) {
  return (
    <div
      aria-hidden="true"
      className={`animate-pulse rounded-[6px] bg-deck/90 ${className}`}
    />
  );
}

export function PageFallbackSkeleton() {
  const { t } = usePreferences();
  return (
    <div
      role="status"
      aria-live="polite"
      aria-label={t('common.loadingView')}
      className="space-y-6"
    >
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div className="space-y-2">
          <SkeletonBlock className="h-7 w-48" />
          <SkeletonBlock className="h-4 w-72" />
        </div>
        <SkeletonBlock className="h-9 w-36" />
      </div>
      <div className="surface-card space-y-4 p-6">
        <SkeletonBlock className="h-5 w-40" />
        <SkeletonBlock className="h-40 w-full" />
      </div>
    </div>
  );
}

export function DashboardOverviewSkeleton() {
  const { t } = usePreferences();
  return (
    <section
      role="status"
      aria-live="polite"
      aria-label={t('dashboard.loadingAnalytics')}
      className="surface-card overflow-hidden"
    >
      {/* Primary Equity Band */}
      <div className="flex flex-col gap-5 px-6 py-5 lg:flex-row lg:items-end lg:justify-between">
        <div className="space-y-2.5">
          <SkeletonBlock className="h-4 w-52" />
          <div className="flex items-baseline gap-3">
            <SkeletonBlock className="h-10 w-44" />
            <SkeletonBlock className="h-5 w-28" />
          </div>
        </div>
        <div className="flex flex-wrap gap-5">
          <SkeletonBlock className="h-10 w-24" />
          <SkeletonBlock className="h-10 w-24" />
          <SkeletonBlock className="h-10 w-24" />
          <SkeletonBlock className="h-10 w-24" />
        </div>
      </div>

      {/* KPI Strip */}
      <div className="grid grid-cols-2 divide-y divide-hairline border-y border-hairline bg-abyss/35 sm:grid-cols-3 lg:grid-cols-5 lg:divide-x lg:divide-y-0">
        {Array.from({ length: 5 }, (_, idx) => (
          <div key={idx} className="space-y-2 px-5 py-3.5">
            <SkeletonBlock className="h-3 w-20" />
            <SkeletonBlock className="h-6 w-24" />
            <SkeletonBlock className="h-3 w-16" />
          </div>
        ))}
      </div>

      {/* Equity Chart placeholder matching exact 310px height */}
      <div className="px-6 py-5">
        <SkeletonBlock className="mb-3 h-4 w-36" />
        <SkeletonBlock className="h-[310px] w-full rounded-[8px]" />
      </div>
    </section>
  );
}

export function CalendarSkeleton() {
  const { t } = usePreferences();
  return (
    <div
      role="status"
      aria-live="polite"
      aria-label={t('calendar.loading')}
      className="space-y-6"
    >
      {/* 4-column summary strip */}
      <div className="surface-card grid grid-cols-2 divide-y divide-hairline overflow-hidden sm:grid-cols-4 sm:divide-x sm:divide-y-0">
        {Array.from({ length: 4 }, (_, idx) => (
          <div key={idx} className="space-y-2 px-5 py-4">
            <SkeletonBlock className="h-3 w-24" />
            <SkeletonBlock className="h-7 w-28" />
            <SkeletonBlock className="h-3 w-20" />
          </div>
        ))}
      </div>

      {/* Mobile agenda skeletons */}
      <div className="space-y-2.5 md:hidden">
        {Array.from({ length: 5 }, (_, idx) => (
          <SkeletonBlock key={idx} className="h-[74px] w-full rounded-[8px]" />
        ))}
      </div>

      {/* Desktop grid skeletons */}
      <div className="hidden space-y-2.5 md:block">
        <SkeletonBlock className="h-11 w-full rounded-[10px]" />
        {Array.from({ length: 5 }, (_, rowIdx) => (
          <div
            key={rowIdx}
            className="grid grid-cols-[repeat(7,minmax(0,1fr))_118px] gap-2.5"
          >
            {Array.from({ length: 8 }, (_, colIdx) => (
              <SkeletonBlock
                key={colIdx}
                className="h-[116px] w-full rounded-[8px]"
              />
            ))}
          </div>
        ))}
      </div>
    </div>
  );
}

export function TableSkeleton({
  rows = 6,
  columns = 6,
  label,
}: {
  rows?: number;
  columns?: number;
  label?: string;
}) {
  const { t } = usePreferences();
  return (
    <section
      role="status"
      aria-live="polite"
      aria-label={label ?? t('common.loading')}
      className="surface-card overflow-hidden"
    >
      <div className="border-b border-hairline bg-deck/70 px-5 py-3">
        <SkeletonBlock className="h-3.5 w-full max-w-2xl" />
      </div>
      <div className="divide-y divide-hairline">
        {Array.from({ length: rows }, (_, rIdx) => (
          <div
            key={rIdx}
            className="grid items-center gap-4 px-5 py-3.5"
            style={{
              gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))`,
            }}
          >
            {Array.from({ length: columns }, (_, cIdx) => (
              <SkeletonBlock
                key={cIdx}
                className={`h-4 ${cIdx === 0 ? 'w-24' : 'w-16'}`}
              />
            ))}
          </div>
        ))}
      </div>
    </section>
  );
}
