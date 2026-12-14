import type { ChatError } from '../api/types';
import styles from './ErrorNotice.module.css';

// A bold first line, so the notice does not rely on colour alone (docs/ui.md section 13.7).
export function errorLeadIn(code?: string): string {
  switch (code) {
    case 'RATE_LIMITED':
      return 'Too many requests';
    case 'MODEL_UNAVAILABLE':
    case 'BOOKING_SERVICE_UNAVAILABLE':
      return 'The assistant is unavailable';
    case 'VALIDATION_ERROR':
      return 'Please check your message';
    case undefined:
      // No code: a network failure, a closed connection or nginx's own HTML 502 page.
      return 'Connection problem';
    default:
      return 'Something went wrong';
  }
}

export function ErrorNotice({ error }: { error: ChatError }) {
  const meta = [error.code, error.correlationId].filter(Boolean).join(' ');
  // Only the rate limit is a warning: the user can simply try again in a moment.
  const variant = error.code === 'RATE_LIMITED' ? styles.warning : styles.danger;
  return (
    <div className={`${styles.notice} ${variant}`}>
      <p className={styles.lead}>{errorLeadIn(error.code)}</p>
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
