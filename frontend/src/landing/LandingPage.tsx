import styles from './LandingPage.module.css';

const DISCLAIMER =
  'Independent demo project, not affiliated with any airline. All flights, prices and bookings are fictional.';

const ASK = [
  'Search flights to and from Dubai',
  'Baggage and fare rules',
  'Book a flight, with a confirmation step before anything is booked',
  'Cancel a booking',
];

const NETWORK = [
  'London',
  'Paris',
  'Frankfurt',
  'Cairo',
  'Riyadh',
  'Mumbai',
  'Delhi',
  'Bangkok',
  'Singapore',
  'Sydney',
  'New York',
  'Johannesburg',
];

export function LandingPage({ onAskAssistant }: { onAskAssistant: () => void }) {
  return (
    <>
      <div className={styles.strip}>{DISCLAIMER}</div>
      <header className={styles.brand}>
        <span className={styles.name}>Oases Airlines</span>
      </header>
      <main className={styles.main}>
        <section className={styles.hero}>
          <h1>Fly with Oases Airlines</h1>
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
          <p>
            Every flight starts or ends at our hub in Dubai (DXB). We fly between Dubai and {NETWORK.join(', ')}.
          </p>
        </section>
      </main>
      <footer className={styles.footer}>{DISCLAIMER}</footer>
    </>
  );
}
