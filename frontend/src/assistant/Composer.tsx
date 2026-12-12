import { useId } from 'react';
import type { KeyboardEvent, RefObject } from 'react';
import styles from './Composer.module.css';

interface Props {
  value: string;
  onChange: (value: string) => void;
  onSend: () => void;
  onStop: () => void;
  streaming: boolean;
  textareaRef: RefObject<HTMLTextAreaElement | null>;
}

export const MAX_MESSAGE_LENGTH = 2000;

export function Composer({ value, onChange, onSend, onStop, streaming, textareaRef }: Props) {
  const id = useId();
  const blank = value.trim() === '';

  const onKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    // isComposing: Enter that confirms an IME candidate must not send.
    if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault();
      if (!streaming && !blank) onSend();
    }
  };

  return (
    <form
      className={styles.composer}
      onSubmit={(event) => {
        event.preventDefault();
        if (!streaming && !blank) onSend();
      }}
    >
      <label htmlFor={id} className={styles.label}>
        Message
      </label>
      <textarea
        id={id}
        ref={textareaRef}
        className={styles.textarea}
        rows={2}
        maxLength={MAX_MESSAGE_LENGTH}
        placeholder="Ask about flights, baggage or a booking"
        value={value}
        onChange={(event) => onChange(event.target.value)}
        onKeyDown={onKeyDown}
      />
      <div className={styles.buttons}>
        {streaming && (
          <button type="button" className={styles.stop} onClick={onStop}>
            Stop
          </button>
        )}
        <button type="submit" className={styles.send} disabled={streaming || blank}>
          Send
        </button>
      </div>
    </form>
  );
}
