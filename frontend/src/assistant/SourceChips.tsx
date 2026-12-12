import type { SourceRef } from '../api/types';
import styles from './SourceChips.module.css';

export function SourceChips({ sources }: { sources: SourceRef[] }) {
  if (sources.length === 0) return null;
  return (
    <ul className={styles.chips} aria-label="Sources">
      {sources.map((s) => (
        <li
          key={`${s.source}#${s.section}`}
          className={styles.chip}
          title={`${s.title} - ${s.section} (${s.source})`}
        >
          <span>{s.section}</span> <span className={styles.file}>{s.source}</span>
        </li>
      ))}
    </ul>
  );
}
