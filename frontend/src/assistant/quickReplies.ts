import type { ChatMessage, ChatStatus } from './useChat';

const CONFIRMATION_WORDS = ['yes', 'confirm', 'shall i', 'do you want', 'would you like me to', 'go ahead'];

// A confirmation question the system prompt asks for ("... shall I book it? (yes/no)"), not an open
// question like "Which flight would you like?". Reads the raw Markdown source: signs such as ** do
// not get in the way of the words, so nothing is stripped.
export function isConfirmationQuestion(text: string): boolean {
  const lines = text.split('\n').filter((line) => line.trim() !== '');
  const lastLine = (lines.at(-1) ?? '').toLowerCase();
  return lastLine.includes('?') && CONFIRMATION_WORDS.some((word) => lastLine.includes(word));
}

// A wrong guess is harmless: the button only sends "Yes" or "No" like typed text, so the
// server-side guard and the model's own check still apply.
export function showQuickReplies(messages: ChatMessage[], status: ChatStatus): boolean {
  const last = messages.at(-1);
  return (
    status === 'idle' &&
    last !== undefined &&
    last.role === 'assistant' &&
    last.status === 'done' &&
    isConfirmationQuestion(last.text)
  );
}
