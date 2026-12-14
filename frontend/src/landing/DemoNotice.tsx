import shared from '../shared/shared.module.css';
import styles from './DemoNotice.module.css';

export function DemoNotice() {
  return (
    <section id="demo" className={styles.section} aria-labelledby="demo-title">
      <div className={shared.container}>
        <div className={styles.notice}>
          <h2 id="demo-title" className={shared.title}>
            An independent demo
          </h2>
          <p className={styles.text}>
            Oases Airlines is a fictional airline made for a software demo. It is not affiliated with
            any airline, and its flights, fares, bookings and support tickets are invented. Airports
            and cities are real. The assistant is an AI language model and can make mistakes, so
            please do not enter real personal information: use made-up names and email addresses.
          </p>
        </div>
      </div>
    </section>
  );
}
