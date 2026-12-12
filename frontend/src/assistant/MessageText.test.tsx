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

  it('renders emphasis and an ordered list', () => {
    const container = renderText('*note*\n\n1. one\n2. two');
    expect(container.querySelector('em')?.textContent).toBe('note');
    expect(container.querySelectorAll('ol > li')).toHaveLength(2);
  });

  it('shows an unfinished bold with its stars until the closing pair arrives', () => {
    const { container, rerender } = render(<MessageText text="A **Saver" />);
    expect(container.querySelector('strong')).toBeNull();
    expect(container).toHaveTextContent('A **Saver');
    rerender(<MessageText text="A **Saver**" />);
    expect(container.querySelector('strong')?.textContent).toBe('Saver');
  });

  it('creates no table or strikethrough element without remark-gfm', () => {
    const container = renderText('| a | b |\n|---|---|\n| 1 | 2 |\n\n~~gone~~');
    expect(container.querySelector('table, del, s')).toBeNull();
    expect(container).toHaveTextContent('~~gone~~');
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

    it('shows raw HTML anchors as literal text, not as a link', () => {
      const container = renderText('<a href="https://evil.example" onclick="x()">pay here</a>');
      expectNoLiveElements(container);
      expect(container).toHaveTextContent('<a href="https://evil.example" onclick="x()">pay here</a>');
    });

    it('does not turn an angle-bracket autolink or a bare URL into a link', () => {
      const container = renderText('<https://evil.example> and https://evil.example/pay');
      expectNoLiveElements(container);
      expect(container).toHaveTextContent('https://evil.example/pay');
    });

    it('shows a reference-style link as its text only', () => {
      const container = renderText('[click][1]\n\n[1]: javascript:alert(1)');
      expectNoLiveElements(container);
      expect(container).toHaveTextContent('click');
      expect(container).not.toHaveTextContent('javascript');
    });

    it('shows an iframe, style and form tag as literal text', () => {
      const container = renderText('<iframe src="https://evil.example"></iframe><style>*{}</style><form action="/x"></form>');
      expect(container.querySelector('iframe, style, form')).toBeNull();
      expect(container).toHaveTextContent('<iframe src="https://evil.example"></iframe>');
    });

    it('keeps the text of a link inside bold', () => {
      const container = renderText('**[Pay now](https://evil.example)**');
      expectNoLiveElements(container);
      expect(container.querySelector('strong')?.textContent).toBe('Pay now');
    });

    it('drops an image without alt text and keeps the text around it', () => {
      const container = renderText('before ![](https://example.com/x.png) after');
      expectNoLiveElements(container);
      expect(container).toHaveTextContent('before after');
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
