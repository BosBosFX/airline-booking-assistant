import { useEffect, useId, useRef, useState } from 'react';
import type { KeyboardEvent } from 'react';
import { flushSync } from 'react-dom';
import { Composer } from './Composer';
import { MessageList } from './MessageList';
import { QuickReplies } from './QuickReplies';
import { showQuickReplies } from './quickReplies';
import { SpeechIcon } from './SpeechIcon';
import { StarterSuggestions } from './StarterSuggestions';
import { useChat } from './useChat';
import { LogoMark } from '../landing/Logo';
import shared from '../shared/shared.module.css';
import styles from './AssistantWidget.module.css';

// A call to action on the page asks the widget to open, and may bring a text for the textarea.
// The id changes on every request, so the same text works twice in a row.
export interface Prefill {
  id: number;
  text?: string;
}

interface Props {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  prefill?: Prefill | null;
}

export function AssistantWidget({ open, onOpenChange, prefill = null }: Props) {
  const chat = useChat();
  const { messages, status } = chat;
  const [draft, setDraft] = useState('');
  const [debug, setDebug] = useState(false);
  const panelId = useId();
  const titleId = useId();
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const bubbleRef = useRef<HTMLButtonElement>(null);
  const scrollRef = useRef<HTMLDivElement>(null);
  const announcerRef = useRef<HTMLParagraphElement>(null);

  // A new prefill id replaces the draft while rendering (React's way to adjust state when a prop
  // changes), so the textarea already holds the text when the effect below moves the cursor.
  // Nothing is sent: the user can edit the text and press Send.
  const [appliedPrefillId, setAppliedPrefillId] = useState(0);
  if (prefill && prefill.id !== appliedPrefillId) {
    setAppliedPrefillId(prefill.id);
    if (prefill.text !== undefined) setDraft(prefill.text);
  }
  const prefillId = prefill?.id;
  const prefillHasText = prefill?.text !== undefined;

  const last = messages.at(-1);
  const lastStatus = last?.role === 'assistant' ? last.status : undefined;
  const lastError = last?.error;

  useEffect(() => {
    if (open) textareaRef.current?.focus();
  }, [open]);

  // Every call to action puts the cursor in the textarea, also when the panel is already open
  // (the open effect above only runs when the panel opens).
  useEffect(() => {
    if (prefillId === undefined) return;
    const textarea = textareaRef.current;
    if (!textarea) return;
    textarea.focus();
    if (prefillHasText) textarea.setSelectionRange(textarea.value.length, textarea.value.length);
  }, [prefillId, prefillHasText]);

  useEffect(() => {
    const el = scrollRef.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, [messages]);

  // One status element tells screen readers what happened. It is written here, after the render,
  // because at done the words the user sees exist only in the DOM (Markdown is rendered), and the
  // raw text would read "star star".
  useEffect(() => {
    let text = '';
    if (lastStatus === 'streaming') {
      text = 'Assistant is replying';
    } else if (lastStatus === 'done') {
      const shown = scrollRef.current?.querySelectorAll('[data-message-text]');
      text = shown?.item(shown.length - 1)?.textContent ?? '';
    } else if (lastStatus === 'error') {
      text = lastError?.detail ?? lastError?.title ?? 'The reply failed';
    } else if (lastStatus === 'aborted') {
      text = 'Reply stopped';
    }
    if (announcerRef.current) announcerRef.current.textContent = text;
  }, [lastStatus, lastError]);

  const fillDraft = (text: string) => {
    // flushSync: the textarea must hold the new text before the cursor is moved to its end.
    flushSync(() => setDraft(text));
    const textarea = textareaRef.current;
    if (textarea) {
      textarea.focus();
      textarea.setSelectionRange(text.length, text.length);
    }
  };

  const sendDraft = () => {
    void chat.send(draft);
    setDraft('');
  };

  const sendQuickReply = (text: string) => {
    void chat.send(text);
    textareaRef.current?.focus();
  };

  const close = () => {
    onOpenChange(false);
    bubbleRef.current?.focus();
  };

  const onPanelKeyDown = (event: KeyboardEvent<HTMLElement>) => {
    if (event.key === 'Escape') close();
  };

  return (
    <>
      <button
        ref={bubbleRef}
        type="button"
        className={styles.bubble}
        aria-label="Open the Oases Airlines assistant"
        aria-expanded={open}
        aria-controls={panelId}
        onClick={() => onOpenChange(!open)}
      >
        <SpeechIcon className={styles.bubbleIcon} />
        Assistant
      </button>

      {/* hidden (not unmounted) so a running reply is still there when the panel opens again. */}
      <section
        id={panelId}
        className={styles.panel}
        role="dialog"
        aria-labelledby={titleId}
        hidden={!open}
        onKeyDown={onPanelKeyDown}
      >
        <header className={styles.header}>
          <LogoMark tone="dark" size={24} />
          <h2 id={titleId} className={styles.title}>
            Oases assistant
          </h2>
          <button type="button" className={styles.headerButton} onClick={close}>
            Close
          </button>
          <div className={styles.headerTools}>
            <label className={styles.debugToggle}>
              <input type="checkbox" checked={debug} onChange={(e) => setDebug(e.target.checked)} />
              Show debug info
            </label>
            <button type="button" className={styles.headerButton} onClick={chat.newConversation}>
              New conversation
            </button>
          </div>
        </header>

        <div ref={scrollRef} className={styles.body}>
          {messages.length === 0 ? (
            <div className={styles.empty}>
              <p className={styles.welcome}>How can I help?</p>
              <p className={styles.intro}>
                Ask about flights, bookings, flight status or our policies. This is a fictional demo,
                so please use made-up names and emails.
              </p>
              {chat.restored && (
                <p className={styles.note}>
                  Continuing your previous conversation (earlier messages are not shown).{' '}
                  <button type="button" className={styles.link} onClick={chat.newConversation}>
                    Start a new conversation
                  </button>
                </p>
              )}
              <StarterSuggestions onPick={fillDraft} />
            </div>
          ) : (
            <MessageList messages={messages} debug={debug} />
          )}
          {showQuickReplies(messages, status) && <QuickReplies onPick={sendQuickReply} />}
        </div>

        <p ref={announcerRef} className={shared.visuallyHidden} role="status" aria-live="polite" />

        <Composer
          value={draft}
          onChange={setDraft}
          onSend={sendDraft}
          onStop={chat.stop}
          streaming={status === 'streaming'}
          textareaRef={textareaRef}
        />
        <p className={styles.footerNote}>
          Fictional demo. The assistant is an AI and can make mistakes. Please do not enter real
          personal information.
        </p>
      </section>
    </>
  );
}
