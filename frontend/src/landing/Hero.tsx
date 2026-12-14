import { Chevron } from '../shared/Chevron';
import shared from '../shared/shared.module.css';
import { HERO_SUGGESTIONS } from './prefills';
import styles from './Hero.module.css';

interface Props {
  onAskAssistant: (prefill?: string) => void;
}

export function Hero({ onAskAssistant }: Props) {
  return (
    <section className={styles.hero} aria-labelledby="hero-title">
      <div className={`${shared.container} ${styles.grid}`}>
        <div className={styles.text}>
          <p className={styles.eyebrow}>A fictional airline based in Dubai</p>
          <h1 id="hero-title" className={styles.title}>
            Your journey, in a <em>conversation</em>.
          </h1>
          <p className={styles.lead}>
            Ask the Oases assistant to find a flight, book it, manage a booking or check a flight
            status. It never books or cancels anything until you say yes.
          </p>
          <div className={styles.actions}>
            <button
              type="button"
              className={`${shared.btn} ${shared.gold}`}
              onClick={() => onAskAssistant()}
            >
              Ask the assistant
            </button>
            <a href="#destinations" className={`${shared.btn} ${shared.outlineDark}`}>
              See destinations
            </a>
          </div>
          <div className={styles.suggestions}>
            <p className={styles.suggestionsLabel}>Or start with</p>
            <ul className={styles.suggestionList}>
              {HERO_SUGGESTIONS.map((s) => (
                <li key={s.label}>
                  <button
                    type="button"
                    className={styles.suggestion}
                    onClick={() => onAskAssistant(s.prefill)}
                  >
                    {s.label}
                    <Chevron />
                  </button>
                </li>
              ))}
            </ul>
          </div>
        </div>
        <svg
          className={styles.drawing}
          viewBox="0 0 480 360"
          aria-hidden="true"
          focusable="false"
        >
          <circle className={styles.sun} cx="300" cy="150" r="84" />
          <path className={styles.dune1} d="M0 360V250C80 210 160 215 240 250S400 290 480 235V360Z" />
          <path className={styles.crest} d="M0 250C80 210 160 215 240 250S400 290 480 235" />
          <path className={styles.dune2} d="M0 360V292C100 258 190 270 280 298S410 330 480 292V360Z" />
        </svg>
      </div>
    </section>
  );
}
