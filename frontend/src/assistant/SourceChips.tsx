import type { SourceRef } from '../api/types';
import styles from './SourceChips.module.css';

export function SourceChips({ sources }: { sources: SourceRef[] }) {
  if (sources.length === 0) return null;
  return (
    <div className={styles.row}>
      {/* The list has its own accessible name; the visible label is only for the eye. */}
      <span className={styles.label} aria-hidden="true">
        Sources
      </span>
      <ul className={styles.chips} aria-label="Sources">
        {sources.map((s) => (
          <li
            key={`${s.source}#${s.section}`}
            className={styles.chip}
            title={`${s.title} - ${s.section} (${s.source})`}
          >
            <span className={styles.section}>{s.section}</span>{' '}
            <span className={styles.file}>{s.source}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}
