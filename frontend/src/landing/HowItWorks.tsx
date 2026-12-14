import shared from '../shared/shared.module.css';
import styles from './HowItWorks.module.css';

const STEPS = [
  {
    title: 'Tell it what you need',
    text: 'Say where and when you want to fly, or which booking to change. The assistant asks for any detail it is missing.',
  },
  {
    title: 'Review the summary',
    text: 'You see the flight, fare, passengers, contact email and total price in AED, or the refund you would get.',
  },
  {
    title: 'Say yes',
    text: 'Only your explicit yes books or cancels. Answer with the Yes and No buttons, or type it.',
  },
];

export function HowItWorks() {
  return (
    <section id="how" className={styles.section} aria-labelledby="how-title">
      <div className={shared.container}>
        <p className={shared.eyebrow}>How it works</p>
        <h2 id="how-title" className={shared.title}>
          Nothing happens without your yes
        </h2>
        <p className={shared.lead}>
          Booking and cancelling both work in two steps, and the booking system itself checks them.
        </p>
        <ol className={styles.steps}>
          {STEPS.map((step, index) => (
            <li key={step.title} className={styles.step}>
              <span className={styles.number} aria-hidden="true">
                {index + 1}
              </span>
              <h3 className={styles.stepTitle}>{step.title}</h3>
              <p className={styles.text}>{step.text}</p>
            </li>
          ))}
        </ol>
      </div>
    </section>
  );
}
