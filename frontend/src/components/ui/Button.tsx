import type { ButtonHTMLAttributes } from 'react';

export type ButtonVariant =
  | 'primary'
  | 'secondary'
  | 'ghost'
  | 'danger'
  | 'dangerOutline';

export type ButtonSize = 'sm' | 'md' | 'lg';

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
  primary:
    'bg-harbor text-on-solid shadow-xs hover:bg-harbor-bright active:scale-[0.985]',
  secondary:
    'border border-hairline-strong bg-deck text-cream hover:bg-deck-hover active:scale-[0.985]',
  ghost:
    'border border-hairline-strong bg-transparent text-mist hover:bg-deck hover:text-cream active:scale-[0.985]',
  danger:
    'bg-loss-solid text-on-solid shadow-xs hover:bg-loss-solid/90 active:scale-[0.985]',
  dangerOutline:
    'border border-loss/40 bg-loss/10 text-loss hover:bg-loss/20 active:scale-[0.985]',
};

const SIZE_CLASSES: Record<ButtonSize, string> = {
  sm: 'h-8 px-3 text-xs',
  md: 'h-9 px-3.5 text-xs',
  lg: 'h-10 px-4 text-sm',
};

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  fullWidth?: boolean;
}

export function Button({
  variant = 'secondary',
  size = 'md',
  fullWidth = false,
  type = 'button',
  className = '',
  ...props
}: ButtonProps) {
  return (
    <button
      type={type}
      {...props}
      className={`inline-flex shrink-0 items-center justify-center gap-1.5 rounded-[6px] font-semibold transition-all duration-150 disabled:cursor-not-allowed disabled:opacity-50 ${VARIANT_CLASSES[variant]} ${SIZE_CLASSES[size]} ${fullWidth ? 'w-full' : ''} ${className}`}
    />
  );
}
