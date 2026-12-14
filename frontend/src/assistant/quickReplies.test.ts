import { describe, expect, it } from 'vitest';
import { isConfirmationQuestion, showQuickReplies } from './quickReplies';
import type { ChatMessage } from './useChat';

function assistant(text: string, status: ChatMessage['status'] = 'done'): ChatMessage {
  return { id: 'a', role: 'assistant', text, status, sources: [] };
}

const user: ChatMessage = { id: 'u', role: 'user', text: 'hi', status: 'done', sources: [] };

describe('isConfirmationQuestion', () => {
  it.each([
    'Is the email correct, and shall I book it? (yes/no)',
    'Cancel anyway? (yes/no)',
    'Do you want me to cancel it?',
    'Would you like me to go ahead?',
    'Please confirm: is this right?',
    'Reply yes to continue?',
    'SHALL I BOOK IT?',
    'I found two flights.\nWould you like me to book the first one?',
    '**Do you want me to cancel it?**\n',
    'Do you want me to search another date?',
    'Would you like me to search another date?',
    'No flight on that day. Shall I search the next day? (yes/no)',
    'Please confirm: shall I book it?',
    'Whatever you prefer, shall I book it?',
  ])('matches "%s"', (text) => {
    expect(isConfirmationQuestion(text)).toBe(true);
  });

  it.each([
    'Which flight would you like?',
    'Your booking is confirmed.',
    'Shall I book it',
    'What is your last name?',
    'Reply yes to continue',
    'Can you tell me the date?',
    'Is that all?',
    'What date would you like me to search?',
    'Which flight would you like me to book?',
    'How many passengers do you want to book for?',
    'When do you want to fly?',
    'I found no flight that day. What date would you like me to search instead?',
    '**What date would you like me to search?**',
    'Sure. Where would you like me to look?',
    '   \n  ',
    '',
  ])('does not match "%s"', (text) => {
    expect(isConfirmationQuestion(text)).toBe(false);
  });

  it('matches a question wrapped in Markdown bold', () => {
    expect(isConfirmationQuestion('**Shall I book it?** (yes/no)')).toBe(true);
  });

  it('only looks at the last non-empty line', () => {
    expect(isConfirmationQuestion('Shall I book it?\nI found two flights.\n\n')).toBe(false);
    expect(isConfirmationQuestion('Flight OX101 costs 99 AED.\n\nShall I book it?\n\n')).toBe(true);
  });
});

describe('showQuickReplies', () => {
  const question = 'Shall I book it? (yes/no)';

  it('shows them for a finished confirmation question that is last and idle', () => {
    expect(showQuickReplies([user, assistant(question)], 'idle')).toBe(true);
  });

  it('hides them while streaming', () => {
    expect(showQuickReplies([user, assistant(question)], 'streaming')).toBe(false);
    expect(showQuickReplies([user, assistant(question, 'streaming')], 'streaming')).toBe(false);
  });

  it('hides them after an error or an abort', () => {
    expect(showQuickReplies([user, assistant(question, 'error')], 'idle')).toBe(false);
    expect(showQuickReplies([user, assistant(question, 'aborted')], 'idle')).toBe(false);
  });

  it('hides them on an older message', () => {
    expect(showQuickReplies([assistant(question), user], 'idle')).toBe(false);
    expect(showQuickReplies([assistant(question), user, assistant('Done.')], 'idle')).toBe(false);
  });

  it('hides them for an empty list', () => {
    expect(showQuickReplies([], 'idle')).toBe(false);
  });
});
