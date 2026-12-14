import { Chevron } from '../shared/Chevron';
import { STARTERS } from './starters';
import styles from './StarterSuggestions.module.css';

interface Props {
  onPick: (text: string) => void;
}

export function StarterSuggestions({ onPick }: Props) {
  return (
    <section className={styles.starters}>
      <h3 className={styles.heading}>Try asking</h3>
      <ul className={styles.list}>
        {STARTERS.map((text) => (
          <li key={text}>
            <button type="button" className={styles.button} onClick={() => onPick(text)}>
              <span>{text}</span>
              <Chevron className={styles.chevron} />
            </button>
          </li>
        ))}
      </ul>
    </section>
  );
}
