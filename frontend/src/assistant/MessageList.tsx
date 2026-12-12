import type { ChatMessage } from './useChat';
import { MessageItem } from './MessageItem';
import styles from './MessageList.module.css';

interface Props {
  messages: ChatMessage[];
  debug: boolean;
}

// Not a live region: it would read every token. The widget announces through one status element.
export function MessageList({ messages, debug }: Props) {
  return (
    <ol className={styles.list} aria-label="Conversation">
      {messages.map((m) => (
        <MessageItem key={m.id} message={m} debug={debug} />
      ))}
    </ol>
  );
}
