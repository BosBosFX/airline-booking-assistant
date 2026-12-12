import type { ChatMessage } from './useChat';
import { ErrorNotice } from './ErrorNotice';
import { MessageText } from './MessageText';
import { SourceChips } from './SourceChips';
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
        <p className={styles.userText}>{message.text}</p>
      </li>
    );
  }

  return (
    <li className={styles.assistant}>
      {message.text !== '' && <MessageText text={message.text} />}
      {message.status === 'streaming' && message.text === '' && (
        <p className={styles.pending} aria-hidden="true">
          Working on it...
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
