import { Chevron } from '../shared/Chevron';
import shared from '../shared/shared.module.css';
import { DESTINATIONS } from './destinations';
import { destinationPrefill } from './prefills';
import styles from './Destinations.module.css';

interface Props {
  onAskAssistant: (prefill?: string) => void;
}

export function Destinations({ onAskAssistant }: Props) {
  return (
    <section id="destinations" className={styles.section} aria-labelledby="destinations-title">
      <div className={shared.container}>
        <p className={shared.eyebrow}>Destinations</p>
        <h2 id="destinations-title" className={shared.title}>
          From Dubai to {DESTINATIONS.length} cities
        </h2>
        <p className={shared.lead}>
          Oases Airlines flies from its hub at Dubai International Airport (DXB). Choose a city to ask
          the assistant about flights.
        </p>
        <ul className={styles.grid}>
          {DESTINATIONS.map((d) => (
            <li key={d.airport}>
              {/* The spaces between the spans keep the accessible name readable: "London United
                  Kingdom LHR Ask about flights". A button's content is not a heading, so the
                  city is a span, not an h3. */}
              <button
                type="button"
                className={styles.card}
                onClick={() => onAskAssistant(destinationPrefill(d.city))}
              >
                <span className={styles.city}>{d.city}</span>{' '}
                <span className={styles.country}>{d.country}</span>{' '}
                <span className={styles.airport}>{d.airport}</span>{' '}
                <span className={styles.action}>
                  Ask about flights
                  <Chevron />
                </span>
              </button>
            </li>
          ))}
        </ul>
        <p className={styles.footnote}>
          Cities and airports are real. Schedules, aircraft and fares are invented.
        </p>
      </div>
    </section>
  );
}
