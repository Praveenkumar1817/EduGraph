/**
 * Shared state-driven control styles. Visual tokens and primitive component classes live in style.css.
 * A solid accent fill denotes primary actions only.
 */

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger';
export type ButtonSize = 'sm' | 'md' | 'lg';

export function buttonClasses({
  variant = 'secondary',
  size = 'md',
  iconOnly = false,
  className = '',
}: {
  variant?: ButtonVariant;
  size?: ButtonSize;
  iconOnly?: boolean;
  className?: string;
} = {}) {
  const variantClass = `btn-${variant}`;
  const sizeClass = size === 'md' ? '' : `btn-${size}`;
  const iconClass = iconOnly ? 'btn-icon' : '';
  return [variantClass, sizeClass, iconClass, className].filter(Boolean).join(' ');
}

/** A filter or navigation tab that carries an active state. */
export const navItem = (active: boolean) =>
  `inline-flex shrink-0 items-center justify-center gap-1.5 whitespace-nowrap rounded-lg border font-medium transition-colors duration-150 ${
    active
      ? 'border-accent-line bg-accent-tint text-accent-text'
      : 'border-transparent text-ink-2 hover:bg-subtle hover:text-ink'
  }`;

/** A compact segmented control for switching views within a card or workspace. */
export const segmentGroup = 'inline-flex max-w-full items-center gap-0.5 overflow-x-auto rounded-lg bg-subtle p-0.5';
export const segment = (active: boolean) =>
  `inline-flex shrink-0 items-center justify-center gap-1.5 whitespace-nowrap rounded-md px-3 py-1.5 text-xs font-medium transition-colors duration-150 ${
    active ? 'bg-surface text-ink shadow-card dark:bg-canvas' : 'text-ink-2 hover:text-ink'
  }`;
