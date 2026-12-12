import { describe, expect, it } from 'vitest';
import { SseParser } from './sse';

function parseAll(...chunks: string[]) {
  const parser = new SseParser();
  return chunks.flatMap((chunk) => parser.push(chunk));
}

describe('SseParser', () => {
  it('parses a whole event', () => {
    expect(parseAll('event:token\ndata: hello\n\n')).toEqual([{ event: 'token', data: 'hello' }]);
  });

  it('parses several events in one chunk', () => {
    expect(parseAll('event:token\ndata: a\n\nevent:done\ndata: {}\n\n')).toEqual([
      { event: 'token', data: 'a' },
      { event: 'done', data: '{}' },
    ]);
  });

  it('waits for the rest when a chunk ends in the middle of a line', () => {
    const parser = new SseParser();
    expect(parser.push('event:tok')).toEqual([]);
    expect(parser.push('en\ndata: hel')).toEqual([]);
    expect(parser.push('lo\n')).toEqual([]);
    expect(parser.push('\n')).toEqual([{ event: 'token', data: 'hello' }]);
  });

  it('removes exactly one leading space after data:', () => {
    expect(parseAll('event:token\ndata:  up to\n\n')).toEqual([{ event: 'token', data: ' up to' }]);
  });

  it('accepts data: without a space', () => {
    expect(parseAll('event:token\ndata:x\n\n')).toEqual([{ event: 'token', data: 'x' }]);
  });

  it('strips one leading space from the event name', () => {
    expect(parseAll('event: token\ndata: x\n\n')).toEqual([{ event: 'token', data: 'x' }]);
  });

  it('joins several data lines with a newline', () => {
    expect(parseAll('event:token\ndata: line one\ndata: line two\n\n')).toEqual([
      { event: 'token', data: 'line one\nline two' },
    ]);
  });

  it('keeps a token that is only a line break', () => {
    expect(parseAll('event:token\ndata: \ndata: \n\n')).toEqual([{ event: 'token', data: '\n' }]);
  });

  it('ignores comments, id and retry', () => {
    expect(parseAll(': keep-alive\nid: 7\nretry: 100\nevent:token\ndata: x\n\n')).toEqual([
      { event: 'token', data: 'x' },
    ]);
  });

  it('defaults the event name to message', () => {
    expect(parseAll('data: x\n\n')).toEqual([{ event: 'message', data: 'x' }]);
  });

  it('dispatches nothing for an empty event', () => {
    expect(parseAll('\n\n: only a comment\n\n')).toEqual([]);
  });

  it('handles \\r\\n line ends', () => {
    expect(parseAll('event:token\r\ndata: x\r\n\r\n')).toEqual([{ event: 'token', data: 'x' }]);
  });

  it('does not carry the name or data over to the next event', () => {
    expect(parseAll('event:sources\ndata: []\n\ndata: x\n\n')).toEqual([
      { event: 'sources', data: '[]' },
      { event: 'message', data: 'x' },
    ]);
  });

  it('does not dispatch an event that is not finished by an empty line', () => {
    expect(parseAll('event:token\ndata: x\n')).toEqual([]);
  });
});
