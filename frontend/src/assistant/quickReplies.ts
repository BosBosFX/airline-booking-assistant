import type { ChatMessage, ChatStatus } from './useChat';

const CONFIRMATION_WORDS = ['yes', 'confirm', 'shall i', 'do you want', 'would you like me to', 'go ahead'];

// Open questions ("What date would you like me to search?") are answered with a date, a name or a
// choice, so Yes/No makes no sense there even though "would you like me to" is a confirmation phrase.
const QUESTION_WORD = /^(what|which|when|where|who|whom|whose|why|how)\b/;
const LEADING_SIGNS = /^[\s*_>\-("'`#]+/;

function isOpenQuestion(lastLine: string): boolean {
  const beforeQuestionMark = lastLine.slice(0, lastLine.lastIndexOf('?'));
  const lastSentence = beforeQuestionMark.split(/[.!:]/).at(-1) ?? '';
  return QUESTION_WORD.test(lastSentence.replace(LEADING_SIGNS, ''));
}

// A confirmation question the system prompt asks for ("... shall I book it? (yes/no)"), not an open
// question like "Which flight would you like?". Reads the raw Markdown source: signs such as ** do
// not get in the way of the words, so nothing is stripped (except in isOpenQuestion, which looks
// only at the start of the last sentence).
export function isConfirmationQuestion(text: string): boolean {
  const lines = text.split('\n').filter((line) => line.trim() !== '');
  const lastLine = (lines.at(-1) ?? '').toLowerCase();
  return (
    lastLine.includes('?') &&
    !isOpenQuestion(lastLine) &&
    CONFIRMATION_WORDS.some((word) => lastLine.includes(word))
  );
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
