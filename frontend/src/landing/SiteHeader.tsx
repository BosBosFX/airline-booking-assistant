import shared from '../shared/shared.module.css';
import { Logo } from '../shared/Logo';
import styles from './SiteHeader.module.css';

interface Props {
  onAskAssistant: () => void;
}

export function SiteHeader({ onAskAssistant }: Props) {
  return (
    <div className={styles.header}>
      <Logo />
      <nav className={styles.nav} aria-label="Page">
        <a href="#assistant">Assistant</a>
        <a href="#destinations">Destinations</a>
        <a href="#demo">About the demo</a>
      </nav>
      <button
        type="button"
        className={`${shared.btn} ${shared.small} ${shared.primary}`}
        onClick={onAskAssistant}
      >
        Ask the assistant
      </button>
    </div>
  );
}
