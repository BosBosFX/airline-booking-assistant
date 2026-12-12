import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { MessageItem } from './MessageItem';
import { MessageText } from './MessageText';

function renderText(text: string) {
  const { container } = render(<MessageText text={text} />);
  return container;
}

describe('MessageText', () => {
  it('renders bold text as a strong element', () => {
    const container = renderText('A **Saver** fare');
    expect(container.querySelector('strong')?.textContent).toBe('Saver');
  });

  it('renders a list', () => {
    const container = renderText('- a\n- b');
    expect(container.querySelectorAll('ul > li')).toHaveLength(2);
  });

  it('renders a fenced block as pre > code', () => {
    const container = renderText('```\nconst x = 1;\n```');
    expect(container.querySelector('pre > code')?.textContent).toContain('const x = 1;');
  });

  it('shows a heading as its text without a heading element', () => {
    const container = renderText('### Title');
    expect(container).toHaveTextContent('Title');
    expect(container.querySelector('h3')).toBeNull();
  });

  it('marks its wrapper for the screen reader announcement', () => {
    const container = renderText('x');
    expect(container.querySelector('[data-message-text]')).not.toBeNull();
  });

  describe('hostile model text', () => {
    function expectNoLiveElements(container: HTMLElement) {
      expect(container.querySelector('script, img, a')).toBeNull();
      for (const el of container.querySelectorAll('*')) {
        expect(el.hasAttribute('href')).toBe(false);
        expect(el.getAttributeNames().some((name) => name.startsWith('on'))).toBe(false);
      }
    }

    it('shows a script tag as literal text', () => {
      const container = renderText('<script>alert(1)</script>');
      expectNoLiveElements(container);
      expect(container).toHaveTextContent('<script>alert(1)</script>');
    });

    it('shows an img tag with an event handler as literal text', () => {
      const container = renderText('<img src=x onerror="alert(1)">');
      expectNoLiveElements(container);
      expect(container).toHaveTextContent('<img src=x onerror="alert(1)">');
    });

    it('shows a link as its text only', () => {
      const container = renderText('[click](javascript:alert(1))');
      expectNoLiveElements(container);
      expect(container.textContent?.trim()).toBe('click');
    });

    it('creates no img for a Markdown image', () => {
      const container = renderText('![x](https://example.com/x.png)');
      expectNoLiveElements(container);
    });

    it('keeps harmless angle brackets as text', () => {
      const container = renderText('Send it to <email address>.');
      expect(container).toHaveTextContent('<email address>');
    });
  });
});

describe('MessageItem', () => {
  it('shows a user message as typed, without Markdown', () => {
    const { container } = render(
      <ol>
        <MessageItem
          message={{ id: 'u', role: 'user', text: '**x**', status: 'done', sources: [] }}
          debug={false}
        />
      </ol>,
    );
    expect(screen.getByText('**x**')).toBeInTheDocument();
    expect(container.querySelector('strong')).toBeNull();
  });
});
