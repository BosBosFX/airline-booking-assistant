import styles from './Logo.module.css';

type Tone = 'light' | 'dark';

// A gold sun over two dune curves, drawn by us (docs/ui.md section 13.9). Colours come from CSS
// classes, not from var() inside attributes, which older engines ignore.
export function LogoMark({ tone = 'light', size = 32 }: { tone?: Tone; size?: number }) {
  return (
    <svg
      className={`${styles.mark} ${styles[tone]}`}
      viewBox="0 0 32 32"
      width={size}
      height={size}
      aria-hidden="true"
      focusable="false"
    >
      <circle className={styles.sun} cx="16" cy="12" r="6" />
      <path
        className={styles.dune}
        d="M2 25C9 17 15 19 19 23C22 26 27 25 30 21"
        fill="none"
        strokeWidth="2.5"
        strokeLinecap="round"
      />
      <path
        className={styles.dune}
        d="M2 30C10 25 18 28 30 27"
        fill="none"
        strokeWidth="2.5"
        strokeLinecap="round"
        opacity="0.6"
      />
    </svg>
  );
}

// The mark and the wordmark. A plain block, not a link: there is only one page.
export function Logo({ tone = 'light' }: { tone?: Tone }) {
  return (
    <span className={`${styles.logo} ${styles[tone]}`}>
      <LogoMark tone={tone} />
      <span className={styles.words}>
        <span className={styles.name}>Oases</span>
        <span className={styles.sub}>AIRLINES</span>
      </span>
    </span>
  );
}
