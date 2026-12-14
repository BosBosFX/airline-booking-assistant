import shared from '../shared/shared.module.css';
import { DISCLAIMER } from './disclaimer';
import { Logo } from '../shared/Logo';
import styles from './SiteFooter.module.css';

export function SiteFooter() {
  return (
    <footer className={styles.footer}>
      <div className={`${shared.container} ${styles.inner}`}>
        <Logo tone="dark" />
        <div className={styles.notes}>
          <p className={styles.disclaimer}>{DISCLAIMER}</p>
          <p className={styles.small}>Fictional demo. No real booking can be made.</p>
          <p className={styles.small}>
            Fonts: Cormorant Garamond and Inter, under the SIL Open Font License.
          </p>
        </div>
      </div>
    </footer>
  );
}
