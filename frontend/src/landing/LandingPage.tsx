import styles from './LandingPage.module.css';

const DISCLAIMER =
  'Independent demo project, not affiliated with any airline. All flights, prices and bookings are fictional.';

const ASK = [
  'Search flights between our airports',
  'Baggage and fare rules',
  'Book a flight, with a confirmation step before anything is booked',
  'Cancel a booking',
];

const NETWORK = [
  'Amsterdam',
  'London',
  'Paris',
  'Frankfurt',
  'Madrid',
  'Rome',
  'Copenhagen',
  'Dublin',
  'New York',
];

export function LandingPage({ onAskAssistant }: { onAskAssistant: () => void }) {
  return (
    <>
      <div className={styles.strip}>{DISCLAIMER}</div>
      <header className={styles.brand}>
        <span className={styles.name}>Aurora Air</span> <span className={styles.code}>AU</span>
      </header>
      <main className={styles.main}>
        <section className={styles.hero}>
          <h1>Fly with Aurora Air</h1>
          <p>A fictional airline with a booking assistant you can talk to.</p>
          <button type="button" className={styles.cta} onClick={onAskAssistant}>
            Ask the assistant
          </button>
        </section>

        <section>
          <h2>What you can ask</h2>
          <ul>
            {ASK.map((item) => (
              <li key={item}>{item}</li>
            ))}
          </ul>
        </section>

        <section>
          <h2>Our network</h2>
          <p>{NETWORK.join(', ')}, and the other airports in the demo data.</p>
        </section>
      </main>
      <footer className={styles.footer}>{DISCLAIMER}</footer>
    </>
  );
}
