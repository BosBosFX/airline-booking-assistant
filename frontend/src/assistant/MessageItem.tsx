import type { ChatMessage } from './useChat';
import { ErrorNotice } from './ErrorNotice';
import { MessageText } from './MessageText';
import { SourceChips } from './SourceChips';
import shared from '../shared/shared.module.css';
import styles from './MessageItem.module.css';

interface Props {
  message: ChatMessage;
  debug: boolean;
}

const ABORTED_NOTE =
  'Stopped. An action that had already started (for example a booking) may still have completed; ask the assistant to check.';

export function MessageItem({ message, debug }: Props) {
  if (message.role === 'user') {
    // Shown as typed: plain text, no Markdown.
    return (
      <li className={styles.user}>
        {/* Who spoke is also said in words, because side and colour are invisible to a screen
            reader. Outside the text element, so the announcement stays the reply only. */}
        <span className={shared.visuallyHidden}>You said: </span>
        <p className={styles.userText}>{message.text}</p>
      </li>
    );
  }

  return (
    <li className={styles.assistant}>
      <span className={shared.visuallyHidden}>Assistant said: </span>
      {message.text !== '' && <MessageText text={message.text} />}
      {message.status === 'streaming' && message.text === '' && (
        <p className={styles.pending} aria-hidden="true">
          Working on it
          <span className={styles.dots}>
            <span />
            <span />
            <span />
          </span>
        </p>
      )}
      <SourceChips sources={message.sources} />
      {message.status === 'aborted' && <p className={styles.note}>{ABORTED_NOTE}</p>}
      {message.error && <ErrorNotice error={message.error} />}
      {debug && message.correlationId && (
        <p className={styles.debug}>correlation id: {message.correlationId}</p>
      )}
    </li>
  );
}
