import { DISCLAIMER } from './disclaimer';
import styles from './DemoStrip.module.css';

export function DemoStrip() {
  return <div className={styles.strip}>{DISCLAIMER}</div>;
}
