import styles from './QuickReplies.module.css';

interface Props {
  onPick: (text: string) => void;
}

export function QuickReplies({ onPick }: Props) {
  return (
    <div className={styles.replies} role="group" aria-label="Quick replies">
      <button type="button" className={`${styles.button} ${styles.yes}`} onClick={() => onPick('Yes')}>
        Yes
      </button>
      <button type="button" className={`${styles.button} ${styles.no}`} onClick={() => onPick('No')}>
        No
      </button>
    </div>
  );
}
