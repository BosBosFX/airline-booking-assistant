import Markdown from 'react-markdown';
import styles from './MessageText.module.css';

// The allow-list is the sanitiser: react-markdown builds React elements (never an HTML string),
// and nothing outside this list becomes an element. Links, images and headings are unwrapped to
// their text, and raw HTML shows as literal text. Do not add plugins without rehype-sanitize
// (ADR 0010).
const ALLOWED = ['p', 'strong', 'em', 'ul', 'ol', 'li', 'code', 'pre', 'br'];

// data-message-text lets the widget read the words the user sees, for the screen reader status.
export function MessageText({ text }: { text: string }) {
  return (
    <div className={styles.text} data-message-text>
      <Markdown allowedElements={ALLOWED} unwrapDisallowed>
        {text}
      </Markdown>
    </div>
  );
}
