import styles from './SkipLink.module.css';

// The first focusable element on the page. The target <main> has tabIndex -1 so focus moves to it.
export function SkipLink() {
  return (
    <a className={styles.skip} href="#main">
      Skip to main content
    </a>
  );
}
