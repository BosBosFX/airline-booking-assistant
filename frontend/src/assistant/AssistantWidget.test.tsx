import { StrictMode } from 'react';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { App } from '../App';
import {
  done,
  errorEvent,
  mockFetch,
  problemResponse,
  requestBody,
  sources,
  sseResponse,
  token,
} from '../test/sseResponse';
import { STARTERS } from './starters';

const STORED_ID = '6f1c2a9e-3b4d-4c8e-9f20-7a1b2c3d4e5f';
const KEY = 'oases.conversationId';

async function openWidget() {
  const user = userEvent.setup();
  render(<App />);
  await user.click(screen.getByRole('button', { name: 'Open the Oases Airlines assistant' }));
  return user;
}

// Scoped to the conversation: the status region repeats the reply for screen readers.
const inList = () => within(screen.getByRole('list', { name: 'Conversation' }));
const findInList = (text: string | RegExp) => waitFor(() => inList().getByText(text));

const textbox = () => screen.getByRole('textbox', { name: 'Message' });

async function typeAndSend(user: ReturnType<typeof userEvent.setup>, text: string) {
  await user.type(textbox(), text);
  await user.keyboard('{Enter}');
}

// A finished reply, as the server would stream it.
const reply = (text: string, extra: string[] = []) =>
  sseResponse([token(text), ...extra, done()], { headers: { 'X-Correlation-Id': 'corr-1' } });

describe('opening and closing', () => {
  it('opens from the bubble, focuses the textarea and links bubble and panel', async () => {
    await openWidget();
    const dialog = screen.getByRole('dialog', { name: 'Oases assistant' });
    expect(dialog).toBeVisible();
    expect(textbox()).toHaveFocus();
    const bubble = screen.getByRole('button', { name: 'Open the Oases Airlines assistant' });
    expect(bubble).toHaveAttribute('aria-expanded', 'true');
    expect(bubble).toHaveAttribute('aria-controls', dialog.id);
  });

  it('opens from the hero button on the page', async () => {
    const user = userEvent.setup();
    render(<App />);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    // The header and the hero both have this button.
    await user.click(screen.getAllByRole('button', { name: 'Ask the assistant' })[0]!);
    expect(screen.getByRole('dialog')).toBeVisible();
  });

  it('closes on Escape and focuses the bubble', async () => {
    const user = await openWidget();
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Open the Oases Airlines assistant' })).toHaveFocus();
  });

  it('keeps the conversation when it is closed and opened again', async () => {
    mockFetch(reply('Hello there'));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Hello there');
    await user.keyboard('{Escape}');
    await user.click(screen.getByRole('button', { name: 'Open the Oases Airlines assistant' }));
    expect(inList().getByText('Hello there')).toBeVisible();
  });
});

describe('starter suggestions', () => {
  it('shows the three starters with their exact texts', async () => {
    await openWidget();
    expect(screen.getByRole('heading', { name: 'Try asking' })).toBeInTheDocument();
    expect(STARTERS).toEqual([
      'Find flights from Dubai to London tomorrow',
      'How many cabin bags can I bring?',
      'Show my bookings. My email is jane.doe@example.com and my last name is Doe.',
    ]);
    for (const text of STARTERS) {
      expect(screen.getByRole('button', { name: text })).toBeInTheDocument();
    }
  });

  it('fills and focuses the textarea on click, replacing its text, and sends nothing', async () => {
    const fetchMock = mockFetch();
    const user = await openWidget();
    await user.type(textbox(), 'something else');
    await user.click(screen.getByRole('button', { name: STARTERS[1] }));
    expect(textbox()).toHaveValue(STARTERS[1]);
    expect(textbox()).toHaveFocus();
    expect((textbox() as HTMLTextAreaElement).selectionStart).toBe(STARTERS[1].length);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it.each(STARTERS)('fills the textarea with "%s" and sends nothing', async (text) => {
    const fetchMock = mockFetch();
    const user = await openWidget();
    await user.click(screen.getByRole('button', { name: text }));
    expect(textbox()).toHaveValue(text);
    expect(textbox()).toHaveFocus();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('sends the filled starter only when the user presses Send', async () => {
    const fetchMock = mockFetch(reply('Four.'));
    const user = await openWidget();
    await user.click(screen.getByRole('button', { name: STARTERS[1] }));
    expect(fetchMock).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: 'Send' }));
    await findInList('Four.');
    expect(requestBody(fetchMock)).toMatchObject({ message: STARTERS[1] });
  });

  it('are not shown while a reply streams', async () => {
    mockFetch((signal) => sseResponse([], { stayOpen: true, signal }));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    expect(screen.queryByRole('heading', { name: 'Try asking' })).not.toBeInTheDocument();
  });

  it('shows them below the "continuing" note when the id came from storage', async () => {
    localStorage.setItem(KEY, STORED_ID);
    await openWidget();
    expect(screen.getByText(/Continuing your previous conversation/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: STARTERS[0] })).toBeInTheDocument();
  });

  it('does not show the note for a new id', async () => {
    await openWidget();
    expect(screen.queryByText(/Continuing your previous conversation/)).not.toBeInTheDocument();
  });

  it('are gone after a message is sent and back after New conversation', async () => {
    mockFetch(reply('Hello'));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Hello');
    expect(screen.queryByRole('button', { name: STARTERS[0] })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'New conversation' }));
    expect(screen.getByRole('button', { name: STARTERS[0] })).toBeInTheDocument();
  });

  it('does not show the note for a new id under StrictMode (initialiser runs twice in dev)', async () => {
    const user = userEvent.setup();
    render(
      <StrictMode>
        <App />
      </StrictMode>,
    );
    await user.click(screen.getByRole('button', { name: 'Open the Oases Airlines assistant' }));
    expect(screen.queryByText(/Continuing your previous conversation/)).not.toBeInTheDocument();
  });

  it('Start a new conversation in the note replaces the stored id', async () => {
    localStorage.setItem(KEY, STORED_ID);
    const user = await openWidget();
    await user.click(screen.getByRole('button', { name: 'Start a new conversation' }));
    expect(localStorage.getItem(KEY)).not.toBe(STORED_ID);
    expect(screen.queryByText(/Continuing your previous conversation/)).not.toBeInTheDocument();
  });
});

describe('sending and streaming', () => {
  it('posts the stored id and the text as typed, never in the URL', async () => {
    localStorage.setItem(KEY, STORED_ID);
    const fetchMock = mockFetch(reply('Hello'));
    const user = await openWidget();
    await typeAndSend(user, 'How many bags?');
    await findInList('Hello');
    expect(requestBody(fetchMock)).toEqual({ conversationId: STORED_ID, message: 'How many bags?' });
    const url = String(fetchMock.mock.calls[0]?.[0]);
    expect(url).toBe('/api/chat/stream');
    expect(url).not.toContain('bags');
    expect(url).not.toContain(STORED_ID);
  });

  it('shows the user message and the tokens in order, then the source chips', async () => {
    mockFetch(
      sseResponse([
        token('You can bring '),
        token('one bag'),
        sources([{ source: 'baggage.md', title: 'Baggage', section: 'Cabin baggage' }]),
        done(),
      ]),
    );
    const user = await openWidget();
    await typeAndSend(user, 'Bags?');
    expect(await findInList('You can bring one bag')).toBeInTheDocument();
    const list = screen.getByRole('list', { name: 'Conversation' });
    const items = within(list).getAllByRole('listitem', { name: '' });
    expect(items[0]).toHaveTextContent('Bags?');
    const chip = screen.getByTitle('Baggage - Cabin baggage (baggage.md)');
    expect(chip).toHaveTextContent('Cabin baggage');
    expect(chip).toHaveTextContent('baggage.md');
  });

  it('clears the textarea after sending', async () => {
    mockFetch(reply('ok'));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    expect(textbox()).toHaveValue('');
  });

  it('Enter sends; Shift+Enter makes a new line and sends nothing', async () => {
    const fetchMock = mockFetch(reply('ok'));
    const user = await openWidget();
    await user.type(textbox(), 'line one');
    await user.keyboard('{Shift>}{Enter}{/Shift}');
    await user.type(textbox(), 'line two');
    expect(fetchMock).not.toHaveBeenCalled();
    expect(textbox()).toHaveValue('line one\nline two');
    await user.keyboard('{Enter}');
    await findInList('ok');
    expect(requestBody(fetchMock)).toMatchObject({ message: 'line one\nline two' });
  });

  it('does not send a blank message', async () => {
    const fetchMock = mockFetch();
    const user = await openWidget();
    expect(screen.getByRole('button', { name: 'Send' })).toBeDisabled();
    await user.type(textbox(), '   ');
    await user.keyboard('{Enter}');
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('limits the message to 2000 characters', async () => {
    await openWidget();
    expect(textbox()).toHaveAttribute('maxlength', '2000');
  });

  it('disables Send, shows Stop and ignores Enter while a reply streams', async () => {
    const fetchMock = mockFetch((signal) => sseResponse([token('Working')], { stayOpen: true, signal }));
    const user = await openWidget();
    await typeAndSend(user, 'First');
    await findInList('Working');
    expect(screen.getByRole('button', { name: 'Stop' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Send' })).toBeDisabled();
    await user.type(textbox(), 'Second');
    await user.keyboard('{Enter}');
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('renders streamed Markdown: **Saver** and " fare" end as strong then text', async () => {
    mockFetch(sseResponse([token('**Saver**'), token(' fare'), done()]));
    const user = await openWidget();
    await typeAndSend(user, 'Fare?');
    await findInList('Saver');
    const strong = inList().getByText('Saver');
    expect(strong.tagName).toBe('STRONG');
    expect(strong.parentElement).toHaveTextContent('Saver fare');
  });

  it('announces the words the user sees at done, not the Markdown source', async () => {
    mockFetch(sseResponse([token('**Saver**'), token(' fare'), done()]));
    const user = await openWidget();
    await typeAndSend(user, 'Fare?');
    await findInList('Saver');
    const status = screen.getByRole('status');
    expect(status.textContent).toBe('Saver fare');
    expect(status).toHaveAttribute('aria-live', 'polite');
  });

  it('announces that the assistant is replying while streaming', async () => {
    mockFetch((signal) => sseResponse([], { stayOpen: true, signal }));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    expect(screen.getByRole('status')).toHaveTextContent('Assistant is replying');
  });
});

describe('quick replies', () => {
  const question = 'I found OX101 for 99 AED. Shall I book it? (yes/no)';

  it('shows Yes and No after a confirmation question and posts "Yes" with the same id', async () => {
    const fetchMock = mockFetch(reply(question), reply('Booked.'));
    const user = await openWidget();
    await typeAndSend(user, 'Book it');
    await screen.findByRole('button', { name: 'Yes' });
    expect(screen.getByRole('button', { name: 'No' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Yes' }));
    await findInList('Booked.');

    const first = requestBody(fetchMock, 0) as { conversationId: string };
    expect(requestBody(fetchMock, 1)).toEqual({ conversationId: first.conversationId, message: 'Yes' });
    expect(screen.queryByRole('button', { name: 'Yes' })).not.toBeInTheDocument();
    expect(textbox()).toHaveFocus();
  });

  it('posts "No" as a normal user message', async () => {
    const fetchMock = mockFetch(reply(question), reply('Okay, not booked.'));
    const user = await openWidget();
    await typeAndSend(user, 'Book it');
    await user.click(await screen.findByRole('button', { name: 'No' }));
    await findInList('Okay, not booked.');
    expect(requestBody(fetchMock, 1)).toMatchObject({ message: 'No' });
    expect(inList().getByText('No')).toBeInTheDocument();
  });

  it('does not show them after the confirmation question ended in an error', async () => {
    mockFetch(sseResponse([token(question), errorEvent({ title: 'Bad Gateway', status: 502, detail: 'Model down' })]));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Model down');
    expect(screen.queryByRole('button', { name: 'Yes' })).not.toBeInTheDocument();
  });

  it('does not show them after Stop', async () => {
    mockFetch((signal) => sseResponse([token(question)], { stayOpen: true, signal }));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList(/Shall I book it/);
    await user.click(screen.getByRole('button', { name: 'Stop' }));
    expect(screen.queryByRole('button', { name: 'Yes' })).not.toBeInTheDocument();
  });

  it('does not show them once the user has answered by typing', async () => {
    mockFetch(reply(question), reply('Booked.'));
    const user = await openWidget();
    await typeAndSend(user, 'Book it');
    await screen.findByRole('button', { name: 'Yes' });
    await typeAndSend(user, 'yes please');
    await findInList('Booked.');
    expect(screen.queryByRole('button', { name: 'Yes' })).not.toBeInTheDocument();
  });

  it('does not show them for an open question', async () => {
    mockFetch(reply('Which flight would you like?'));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Which flight would you like?');
    expect(screen.queryByRole('button', { name: 'Yes' })).not.toBeInTheDocument();
  });

  it('does not show them while the question is still streaming', async () => {
    mockFetch((signal) => sseResponse([token(question)], { stayOpen: true, signal }));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList(/Shall I book it/);
    expect(screen.queryByRole('button', { name: 'Yes' })).not.toBeInTheDocument();
  });
});

describe('errors', () => {
  it('shows detail, code and correlation id of an error event, keeping the partial text', async () => {
    mockFetch(
      sseResponse([
        token('Let me check'),
        errorEvent({
          title: 'Bad Gateway',
          status: 502,
          detail: 'The language model is not available. Please try again later.',
          code: 'MODEL_UNAVAILABLE',
          correlationId: 'corr-err',
        }),
      ]),
    );
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('The language model is not available. Please try again later.');
    expect(inList().getByText('Let me check')).toBeInTheDocument();
    expect(inList().getByText('MODEL_UNAVAILABLE corr-err')).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('The language model is not available.');
  });

  it('shows a 503 problem that arrives before the stream', async () => {
    mockFetch(
      problemResponse(503, {
        title: 'Service Unavailable',
        status: 503,
        detail: 'The booking service is not available. Please try again later.',
        code: 'BOOKING_SERVICE_UNAVAILABLE',
        correlationId: 'corr-503',
      }),
    );
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('The booking service is not available. Please try again later.');
    expect(inList().getByText('BOOKING_SERVICE_UNAVAILABLE corr-503')).toBeInTheDocument();
  });

  it('shows a 429 problem from nginx like any other problem', async () => {
    // The rate limit answers before the request reaches the assistant (docs/ui.md section 6).
    mockFetch(
      problemResponse(429, {
        title: 'Too Many Requests',
        status: 429,
        detail: 'Too many requests from your network address. Please wait a few seconds and try again.',
        instance: '/api/chat/stream',
        code: 'RATE_LIMITED',
        correlationId: 'corr-429',
      }),
    );
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList(
      'Too many requests from your network address. Please wait a few seconds and try again.',
    );
    expect(inList().getByText('RATE_LIMITED corr-429')).toBeInTheDocument();
  });

  it('shows each field of a validation error', async () => {
    mockFetch(
      problemResponse(400, {
        title: 'Bad Request',
        status: 400,
        detail: 'Request validation failed.',
        code: 'VALIDATION_ERROR',
        errors: [{ field: 'message', message: 'must not be blank' }],
      }),
    );
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('message: must not be blank');
  });

  it('shows the generic text for a non-JSON 502 from nginx', async () => {
    mockFetch(new Response('<html>502</html>', { status: 502, headers: { 'Content-Type': 'text/html' } }));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('The assistant could not be reached (HTTP 502).');
  });

  it('shows an error when the stream closes without done', async () => {
    mockFetch(sseResponse([token('half a reply')]));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('The connection closed before the reply was complete.');
    expect(inList().getByText('half a reply')).toBeInTheDocument();
  });

  it('lets the user send again after an error', async () => {
    const fetchMock = mockFetch(new TypeError('Failed to fetch'), reply('Back again'));
    const user = await openWidget();
    await typeAndSend(user, 'One');
    await findInList('The assistant could not be reached. Check that the stack is running.');
    await typeAndSend(user, 'Two');
    await findInList('Back again');
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });
});

describe('stop and new conversation', () => {
  it('Stop keeps the partial text and shows the aborted note', async () => {
    mockFetch((signal) => sseResponse([token('Partial')], { stayOpen: true, signal }));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Partial');
    await user.click(screen.getByRole('button', { name: 'Stop' }));
    expect(inList().getByText('Partial')).toBeInTheDocument();
    expect(inList().getByText(/^Stopped\. An action that had already started/)).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('Reply stopped');
    expect(screen.queryByRole('button', { name: 'Stop' })).not.toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Message' })).toBeEnabled();
  });

  it('can send again after Stop', async () => {
    mockFetch((signal) => sseResponse([token('Partial')], { stayOpen: true, signal }), reply('Second reply'));
    const user = await openWidget();
    await typeAndSend(user, 'One');
    await findInList('Partial');
    await user.click(screen.getByRole('button', { name: 'Stop' }));
    await typeAndSend(user, 'Two');
    await findInList('Second reply');
  });

  it('New conversation clears the list and replaces the stored id', async () => {
    localStorage.setItem(KEY, STORED_ID);
    mockFetch(reply('Hello'));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Hello');
    await user.click(screen.getByRole('button', { name: 'New conversation' }));
    expect(screen.queryByText('Hello')).not.toBeInTheDocument();
    expect(screen.queryByRole('list', { name: 'Conversation' })).not.toBeInTheDocument();
    expect(localStorage.getItem(KEY)).not.toBe(STORED_ID);
  });

  it('New conversation aborts a running stream and the next message uses the new id', async () => {
    localStorage.setItem(KEY, STORED_ID);
    const fetchMock = mockFetch((signal) => sseResponse([token('Partial')], { stayOpen: true, signal }), reply('Fresh'));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Partial');
    await user.click(screen.getByRole('button', { name: 'New conversation' }));
    expect(screen.queryByText('Partial')).not.toBeInTheDocument();
    await typeAndSend(user, 'Again');
    await findInList('Fresh');
    expect(requestBody(fetchMock, 1)).toEqual({ conversationId: localStorage.getItem(KEY), message: 'Again' });
    expect(localStorage.getItem(KEY)).not.toBe(STORED_ID);
  });
});

describe('closing and leaving', () => {
  it('closing the panel does not abort a running reply', async () => {
    let signal: AbortSignal | null | undefined;
    mockFetch((s) => {
      signal = s;
      return sseResponse([token('Working')], { stayOpen: true, signal: s });
    });
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Working');
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(signal?.aborted).toBe(false);
    await user.click(screen.getByRole('button', { name: 'Open the Oases Airlines assistant' }));
    expect(inList().getByText('Working')).toBeVisible();
    expect(screen.getByRole('button', { name: 'Stop' })).toBeInTheDocument();
  });

  it('leaving the page aborts a running reply', async () => {
    let signal: AbortSignal | null | undefined;
    mockFetch((s) => {
      signal = s;
      return sseResponse([token('Working')], { stayOpen: true, signal: s });
    });
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Working');
    window.dispatchEvent(new Event('pagehide'));
    expect(signal?.aborted).toBe(true);
  });

  it('Stop aborts the request itself, not only the display', async () => {
    let signal: AbortSignal | null | undefined;
    mockFetch((s) => {
      signal = s;
      return sseResponse([token('Working')], { stayOpen: true, signal: s });
    });
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Working');
    await user.click(screen.getByRole('button', { name: 'Stop' }));
    expect(signal?.aborted).toBe(true);
  });
});

describe('accessibility', () => {
  it('the conversation list is not a live region, so tokens are not read one by one', async () => {
    mockFetch(reply('Hello'));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Hello');
    const list = screen.getByRole('list', { name: 'Conversation' });
    expect(list.closest('[aria-live]')).toBeNull();
    expect(list.tagName).toBe('OL');
    expect(screen.getAllByRole('status')).toHaveLength(1);
  });

  it('announces nothing but the words: a list and bold become plain text in the status', async () => {
    mockFetch(sseResponse([token('**Saver**\n\n- one\n- two'), done()]));
    const user = await openWidget();
    await typeAndSend(user, 'Fare?');
    await findInList('Saver');
    const text = screen.getByRole('status').textContent ?? '';
    expect(text).toContain('Saver');
    expect(text).toContain('one');
    expect(text).not.toContain('*');
    expect(text).not.toContain('- ');
  });

  it('the textarea has a visible label and the bubble reflects the closed state', async () => {
    const user = userEvent.setup();
    render(<App />);
    const bubble = screen.getByRole('button', { name: 'Open the Oases Airlines assistant' });
    expect(bubble).toHaveAttribute('aria-expanded', 'false');
    await user.click(bubble);
    expect(screen.getByLabelText('Message')).toBe(textbox());
  });
});

describe('sources', () => {
  it('shows no chips for an empty sources array', async () => {
    mockFetch(sseResponse([token('I do not know.'), sources([]), done()]));
    const user = await openWidget();
    await typeAndSend(user, 'Q');
    await findInList('I do not know.');
    expect(screen.queryByRole('list', { name: 'Sources' })).not.toBeInTheDocument();
  });
});

describe('debug toggle', () => {
  it('shows the correlation id from the response header only when on', async () => {
    mockFetch(reply('Hello'));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Hello');
    expect(screen.queryByText('correlation id: corr-1')).not.toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'Show debug info' }));
    expect(inList().getByText('correlation id: corr-1')).toBeInTheDocument();
  });
});

describe('debug toggle for errors', () => {
  it('shows the correlation id of a problem that arrives before the stream', async () => {
    mockFetch(
      problemResponse(503, {
        title: 'Service Unavailable',
        status: 503,
        detail: 'Unavailable.',
        code: 'BOOKING_SERVICE_UNAVAILABLE',
        correlationId: 'corr-503',
      }),
    );
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Unavailable.');
    await user.click(screen.getByRole('checkbox', { name: 'Show debug info' }));
    expect(inList().getByText('correlation id: corr-503')).toBeInTheDocument();
  });

  it('is off by default', async () => {
    await openWidget();
    expect(screen.getByRole('checkbox', { name: 'Show debug info' })).not.toBeChecked();
  });
});

describe('privacy', () => {
  it('stores only the conversation id in localStorage and logs nothing', async () => {
    const consoleSpies = (['log', 'info', 'warn', 'error', 'debug'] as const).map((level) =>
      vi.spyOn(console, level).mockImplementation(() => undefined),
    );
    mockFetch(reply('Reply with secret@example.com'));
    const user = await openWidget();
    await typeAndSend(user, 'My email is secret@example.com');
    await findInList('Reply with secret@example.com');
    expect(localStorage.length).toBe(1);
    expect(localStorage.key(0)).toBe(KEY);
    for (const spy of consoleSpies) expect(spy).not.toHaveBeenCalled();
  });
});

describe('redesigned widget (docs/ui.md section 13.7)', () => {
  it('the closed bubble shows "Assistant" and keeps the longer accessible name', () => {
    render(<App />);
    const bubble = screen.getByRole('button', { name: 'Open the Oases Airlines assistant' });
    expect(bubble).toHaveTextContent('Assistant');
    expect(bubble).toHaveAttribute('aria-expanded', 'false');
  });

  it('the empty state has the greeting, the intro, the starters and the footer note', async () => {
    await openWidget();
    const dialog = screen.getByRole('dialog', { name: 'Oases assistant' });
    expect(within(dialog).getByText('How can I help?')).toBeInTheDocument();
    expect(
      within(dialog).getByText(/Ask about flights, bookings, flight status or our policies\./),
    ).toBeInTheDocument();
    expect(
      within(dialog).getByText(
        'Fictional demo. The assistant is an AI and can make mistakes. Please do not enter real personal information.',
      ),
    ).toBeInTheDocument();
  });

  it('says who spoke in a hidden prefix, outside the text that is announced', async () => {
    mockFetch(reply('Hello there'));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Hello there');
    const items = within(screen.getByRole('list', { name: 'Conversation' })).getAllByRole('listitem', {
      name: '',
    });
    expect(items[0]).toHaveTextContent(/^You said: Hi$/);
    expect(items[1]).toHaveTextContent(/^Assistant said: Hello there$/);
    // The announcement is the reply only.
    const status = screen.getByRole('status');
    expect(status).toHaveTextContent('Hello there');
    expect(status.textContent).not.toContain('Assistant said:');
    expect(items[1]!.querySelector('[data-message-text]')?.textContent).toBe('Hello there');
  });

  it('shows the Sources label above the chips and keeps the list name', async () => {
    mockFetch(
      sseResponse([
        token('Answer'),
        sources([{ source: 'baggage.md', title: 'Baggage', section: 'Cabin baggage' }]),
        done(),
      ]),
    );
    const user = await openWidget();
    await typeAndSend(user, 'Bags?');
    await findInList('Answer');
    const chips = inList().getByRole('list', { name: 'Sources' });
    expect(chips.previousElementSibling).toHaveTextContent('Sources');
  });

  it('shows "Working on it" with the dots before the first token', async () => {
    mockFetch((signal) => sseResponse([], { stayOpen: true, signal }));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList(/Working on it/);
    expect(screen.getByRole('status')).toHaveTextContent('Assistant is replying');
  });

  it('shows a 429 as a warning notice with the lead-in, the detail and the code', async () => {
    mockFetch(
      problemResponse(429, {
        title: 'Too Many Requests',
        status: 429,
        detail: 'Too many requests from your network address. Please wait a few seconds and try again.',
        instance: '/api/chat/stream',
        code: 'RATE_LIMITED',
        correlationId: 'corr-429',
      }),
    );
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Too many requests');
    const meta = inList().getByText('RATE_LIMITED corr-429');
    expect(meta.parentElement?.className).toMatch(/warning/);
    // No timer and nothing hidden: the user can type again at once.
    await user.type(textbox(), 'again');
    expect(screen.getByRole('button', { name: 'Send' })).toBeEnabled();
  });

  it('shows "Connection problem" for a network failure and the generic 502', async () => {
    mockFetch(new Response('<html>Bad Gateway</html>', { status: 502, headers: { 'Content-Type': 'text/html' } }));
    const user = await openWidget();
    await typeAndSend(user, 'Hi');
    await findInList('Connection problem');
    expect(inList().getByText('The assistant could not be reached (HTTP 502).')).toBeInTheDocument();
  });
});
