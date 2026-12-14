import { Chevron } from '../shared/Chevron';
import shared from '../shared/shared.module.css';
import { CAPABILITIES } from './capabilities';
import styles from './Capabilities.module.css';

interface Props {
  onAskAssistant: (prefill?: string) => void;
}

export function Capabilities({ onAskAssistant }: Props) {
  return (
    <section id="assistant" className={styles.section} aria-labelledby="assistant-title">
      <div className={shared.container}>
        <p className={shared.eyebrow}>The assistant</p>
        <h2 id="assistant-title" className={shared.title}>
          What the assistant can do
        </h2>
        <p className={shared.lead}>
          Everything happens in the chat. There is no booking form and no account to create.
        </p>
        <ul className={styles.grid}>
          {CAPABILITIES.map((c) => (
            <li key={c.id} className={styles.card}>
              <h3 className={styles.cardTitle}>{c.title}</h3>
              <p className={styles.text}>{c.text}</p>
              <button type="button" className={styles.action} onClick={() => onAskAssistant(c.prefill)}>
                {c.action}
                <Chevron className={styles.chevron} />
              </button>
            </li>
          ))}
        </ul>
      </div>
    </section>
  );
}
