// Replaces any typed arrow: the self-hosted latin font subsets have no arrow glyph (docs/ui.md
// section 13.4). Decorative, so hidden from assistive technology; it takes the text colour.
export function Chevron({ className }: { className?: string }) {
  return (
    <svg
      className={className}
      viewBox="0 0 12 12"
      width="12"
      height="12"
      aria-hidden="true"
      focusable="false"
    >
      <path
        d="M3 1l5 5-5 5"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.75"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}
