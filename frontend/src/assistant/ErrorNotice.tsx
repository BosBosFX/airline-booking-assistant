import type { ChatError } from '../api/types';
import styles from './ErrorNotice.module.css';

export function ErrorNotice({ error }: { error: ChatError }) {
  const meta = [error.code, error.correlationId].filter(Boolean).join(' ');
  return (
    <div className={styles.notice}>
      <p className={styles.detail}>{error.detail ?? error.title}</p>
      {error.code === 'VALIDATION_ERROR' && error.errors && error.errors.length > 0 && (
        <ul className={styles.fields}>
          {error.errors.map((e) => (
            <li key={`${e.field}: ${e.message}`}>
              {e.field}: {e.message}
            </li>
          ))}
        </ul>
      )}
      {meta !== '' && <p className={styles.meta}>{meta}</p>}
    </div>
  );
}
