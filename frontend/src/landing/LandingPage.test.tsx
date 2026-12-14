import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { LandingPage } from './LandingPage';
import { DESTINATIONS } from './destinations';
import { CAPABILITIES } from './capabilities';

const DISCLAIMER =
  'Independent demo project, not affiliated with any airline. All flights, prices and bookings are fictional.';

function renderPage() {
  const onAsk = vi.fn();
  render(<LandingPage onAskAssistant={onAsk} />);
  return { onAsk, user: userEvent.setup() };
}

describe('landing page structure and copy', () => {
  it('has exactly one h1, with the hero copy', () => {
    renderPage();
    const h1 = screen.getAllByRole('heading', { level: 1 });
    expect(h1).toHaveLength(1);
    expect(h1[0]).toHaveTextContent('Your journey, in a conversation.');
    expect(screen.getByText('A fictional airline based in Dubai')).toBeInTheDocument();
    expect(screen.getByText(/It never books or cancels anything until you say yes\./)).toBeInTheDocument();
  });

  it('has the section headings as h2, in the order of the design', () => {
    renderPage();
    const headings = screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent);
    expect(headings).toEqual([
      'What the assistant can do',
      'Nothing happens without your yes',
      `From Dubai to ${DESTINATIONS.length} cities`,
      'An independent demo',
    ]);
  });

  it('uses the landmarks: banner, page navigation, main and footer', () => {
    renderPage();
    expect(screen.getByRole('banner')).toBeInTheDocument();
    expect(screen.getByRole('navigation', { name: 'Page' })).toBeInTheDocument();
    expect(screen.getByRole('main')).toHaveAttribute('id', 'main');
    expect(screen.getByRole('contentinfo')).toBeInTheDocument();
    // Each section is a named region through aria-labelledby.
    for (const name of [
      'What the assistant can do',
      'Nothing happens without your yes',
      'An independent demo',
    ]) {
      expect(screen.getByRole('region', { name })).toBeInTheDocument();
    }
  });

  it('says it is a fictional demo in the strip and the footer, and in the notice', () => {
    renderPage();
    expect(screen.getAllByText(DISCLAIMER)).toHaveLength(2);
    const strip = screen.getByRole('banner');
    expect(within(strip).getByText(DISCLAIMER)).toBeInTheDocument();
    const footer = screen.getByRole('contentinfo');
    expect(within(footer).getByText(DISCLAIMER)).toBeInTheDocument();
    expect(within(footer).getByText('Fictional demo. No real booking can be made.')).toBeInTheDocument();
    const notice = screen.getByRole('region', { name: 'An independent demo' });
    expect(notice).toHaveTextContent('It is not affiliated with any airline');
    expect(notice).toHaveTextContent('please do not enter real personal information');
  });

  it('shows no airline code on the page', () => {
    renderPage();
    expect(document.body.textContent).not.toMatch(/\bOX\d*\b/);
  });

  it('never types an arrow: the latin font subset has no such glyph', () => {
    renderPage();
    expect(document.body.textContent).not.toMatch(/[←-⇿]/);
  });

  it('shows the six capability cards, each with an h3, in order', () => {
    renderPage();
    const section = screen.getByRole('region', { name: 'What the assistant can do' });
    const titles = within(section)
      .getAllByRole('heading', { level: 3 })
      .map((h) => h.textContent);
    expect(titles).toEqual([
      'Search flights',
      'Book in two steps',
      'Manage your booking',
      'Check a flight status',
      'Get answers from our policies',
      'Reach a person',
    ]);
    expect(CAPABILITIES).toHaveLength(6);
  });

  it('shows the three steps as an ordered list', () => {
    renderPage();
    const section = screen.getByRole('region', { name: 'Nothing happens without your yes' });
    const steps = within(section).getAllByRole('listitem');
    expect(steps).toHaveLength(3);
    expect(steps[0]).toHaveTextContent('Tell it what you need');
    expect(steps[1]).toHaveTextContent('Review the summary');
    expect(steps[2]).toHaveTextContent('Say yes');
    expect(steps[2]!.closest('ol')).not.toBeNull();
  });

  it('has no form, no image and no link except #anchors', () => {
    const { container } = render(<LandingPage onAskAssistant={() => undefined} />);
    expect(container.querySelector('form')).toBeNull();
    expect(container.querySelector('img')).toBeNull();
    for (const a of container.querySelectorAll('[href]')) {
      expect(a.getAttribute('href')).toMatch(/^#/);
    }
  });

  it('has the skip link as the first focusable element, pointing at main', async () => {
    const { user } = renderPage();
    await user.tab();
    const skip = screen.getByRole('link', { name: 'Skip to main content' });
    expect(skip).toHaveFocus();
    expect(skip).toHaveAttribute('href', '#main');
  });
});

describe('destinations', () => {
  it('renders one button per entry of destinations.ts', () => {
    renderPage();
    const section = screen.getByRole('region', { name: `From Dubai to ${DESTINATIONS.length} cities` });
    const buttons = within(section).getAllByRole('button');
    expect(buttons).toHaveLength(DESTINATIONS.length);
    expect(DESTINATIONS).toHaveLength(12);
  });

  it('names a card with its city, country, airport and action', () => {
    renderPage();
    expect(
      screen.getByRole('button', { name: 'London United Kingdom LHR Ask about flights' }),
    ).toBeInTheDocument();
  });

  it('shows the footnote that only the schedule is invented', () => {
    renderPage();
    expect(
      screen.getByText('Cities and airports are real. Schedules, aircraft and fares are invented.'),
    ).toBeInTheDocument();
  });
});

describe('calls to action', () => {
  it('the header and hero "Ask the assistant" buttons ask without a prefill', async () => {
    const { onAsk, user } = renderPage();
    const buttons = screen.getAllByRole('button', { name: 'Ask the assistant' });
    expect(buttons).toHaveLength(2);
    await user.click(buttons[0]!);
    await user.click(buttons[1]!);
    expect(onAsk).toHaveBeenCalledTimes(2);
    expect(onAsk.mock.calls[0]).toEqual([]);
    expect(onAsk.mock.calls[1]).toEqual([]);
  });

  it('"See destinations" is a link to the destinations section', () => {
    renderPage();
    expect(screen.getByRole('link', { name: 'See destinations' })).toHaveAttribute('href', '#destinations');
  });

  it('a hero suggestion asks with its prefill', async () => {
    const { onAsk, user } = renderPage();
    await user.click(screen.getByRole('button', { name: 'Baggage allowance' }));
    expect(onAsk).toHaveBeenCalledWith('How many cabin bags can I bring?');
  });

  it('a capability button asks with its prefill', async () => {
    const { onAsk, user } = renderPage();
    await user.click(screen.getByRole('button', { name: 'Start a booking' }));
    expect(onAsk).toHaveBeenCalledWith('I would like to book a flight.');
  });

  it('a destination card asks with "Find flights from Dubai to {city}" and no date', async () => {
    const { onAsk, user } = renderPage();
    await user.click(screen.getByRole('button', { name: /^New York United States JFK/ }));
    expect(onAsk).toHaveBeenCalledWith('Find flights from Dubai to New York');
  });
});
