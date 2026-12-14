import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { App } from './App';
import { mockFetch } from './test/sseResponse';

// The page and the widget together: a call to action fills the textarea and never sends.

const textbox = () => screen.getByRole('textbox', { name: 'Message' });

describe('calls to action open the widget with a suggestion', () => {
  it('a destination card opens the panel, fills and focuses the textarea, and sends nothing', async () => {
    const fetchMock = mockFetch();
    const user = userEvent.setup();
    render(<App />);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /^London United Kingdom LHR/ }));

    expect(screen.getByRole('dialog', { name: 'Oases assistant' })).toBeVisible();
    expect(textbox()).toHaveValue('Find flights from Dubai to London');
    expect(textbox()).toHaveFocus();
    expect((textbox() as HTMLTextAreaElement).selectionStart).toBe('Find flights from Dubai to London'.length);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('a hero suggestion and a capability button do the same', async () => {
    const fetchMock = mockFetch();
    const user = userEvent.setup();
    render(<App />);

    await user.click(screen.getByRole('button', { name: 'Baggage allowance' }));
    expect(textbox()).toHaveValue('How many cabin bags can I bring?');

    await user.click(screen.getByRole('button', { name: 'Manage a booking' }));
    expect(textbox()).toHaveValue('I would like to look at my booking.');
    expect(textbox()).toHaveFocus();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('the same text works twice in a row, also after the user edited the draft', async () => {
    const user = userEvent.setup();
    render(<App />);
    const card = screen.getByRole('button', { name: /^Paris France CDG/ });

    await user.click(card);
    expect(textbox()).toHaveValue('Find flights from Dubai to Paris');
    await user.type(textbox(), ' next Friday');
    expect(textbox()).toHaveValue('Find flights from Dubai to Paris next Friday');

    await user.click(card);
    expect(textbox()).toHaveValue('Find flights from Dubai to Paris');
    expect(textbox()).toHaveFocus();
  });

  it('"Ask the assistant" opens the widget and leaves the draft untouched', async () => {
    const user = userEvent.setup();
    render(<App />);
    const [header] = screen.getAllByRole('button', { name: 'Ask the assistant' });

    await user.click(header!);
    expect(textbox()).toHaveValue('');
    await user.type(textbox(), 'my own words');

    // The panel is already open: focus still comes back to the textarea.
    await user.click(header!);
    expect(textbox()).toHaveValue('my own words');
    expect(textbox()).toHaveFocus();
  });

  it('works while a reply is streaming: the draft is only text and Send stays disabled', async () => {
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new TextEncoder().encode('event:token\ndata: Working\n\n'));
      },
    });
    mockFetch(new Response(stream, { headers: { 'Content-Type': 'text/event-stream' } }));
    const user = userEvent.setup();
    render(<App />);
    await user.click(screen.getAllByRole('button', { name: 'Ask the assistant' })[0]!);
    await user.type(textbox(), 'Hi');
    await user.keyboard('{Enter}');
    expect(await screen.findByRole('button', { name: 'Stop' })).toBeInTheDocument();

    await user.click(screen.getAllByRole('button', { name: 'Contact support' })[0]!);
    expect(textbox()).toHaveValue('I need help from a person.');
    expect(screen.getByRole('button', { name: 'Send' })).toBeDisabled();
  });
});
