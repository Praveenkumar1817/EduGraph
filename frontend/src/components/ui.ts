/**
 * Class names for the controls that carry a state. Buttons, cards and fields are plain classes in style.css.
 * A solid accent fill means "primary action" and nothing else.
 */

/** A filter or tab that can be selected. */
export const navItem = (active: boolean) =>
  `inline-flex shrink-0 items-center justify-center gap-1.5 whitespace-nowrap rounded-lg border font-medium transition-colors duration-150 ${
    active
      ? 'border-accent-line bg-accent-tint text-accent-text'
      : 'border-transparent text-ink-2 hover:bg-subtle hover:text-ink'
  }`;

/** A segmented control for views inside a page or card. */
export const segmentGroup = 'inline-flex max-w-full items-center gap-0.5 overflow-x-auto rounded-lg bg-subtle p-0.5';
export const segment = (active: boolean) =>
  `inline-flex shrink-0 items-center justify-center gap-1.5 whitespace-nowrap rounded-md px-3 py-1.5 text-xs font-medium transition-colors duration-150 ${
    active ? 'bg-surface text-ink shadow-card dark:bg-canvas' : 'text-ink-2 hover:text-ink'
  }`;
