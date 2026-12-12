import { vi } from 'vitest';

const encoder = new TextEncoder();

// A Response whose body is a ReadableStream of the given chunks, like the server's SSE stream.
// With stayOpen the stream does not end after the chunks (a reply still in progress) and errors
// with an AbortError when the request's signal aborts, as real fetch does.
export function sseResponse(
  chunks: (string | Uint8Array)[],
  options: {
    status?: number;
    headers?: Record<string, string>;
    stayOpen?: boolean;
    signal?: AbortSignal | null;
  } = {},
): Response {
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const chunk of chunks) {
        controller.enqueue(typeof chunk === 'string' ? encoder.encode(chunk) : chunk);
      }
      if (!options.stayOpen) {
        controller.close();
        return;
      }
      options.signal?.addEventListener('abort', () =>
        controller.error(new DOMException('The operation was aborted.', 'AbortError')),
      );
    },
  });
  return new Response(body, {
    status: options.status ?? 200,
    headers: { 'Content-Type': 'text/event-stream', ...options.headers },
  });
}

export function event(name: string, data: string): string {
  // Spring's wire format: no space after "event:", one space after "data:".
  const lines = data.split('\n').map((line) => `data: ${line}`);
  return `event:${name}\n${lines.join('\n')}\n\n`;
}

export const token = (text: string) => event('token', text);
export const sources = (list: object[]) => event('sources', JSON.stringify(list));
export const done = (conversationId = 'x') => event('done', JSON.stringify({ conversationId }));
export const errorEvent = (problem: object) => event('error', JSON.stringify(problem));

export function problemResponse(status: number, problem: object): Response {
  return new Response(JSON.stringify(problem), {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  });
}

// Replaces global fetch. Each call to the mock gets the next scripted answer; the answer can see
// the request's signal (to model an abort).
type Answer = Response | Error | ((signal: AbortSignal | null | undefined) => Response);

export function mockFetch(...answers: Answer[]) {
  const queue = [...answers];
  const fetchMock = vi.fn((_url: string, init?: RequestInit) => {
    const next = queue.shift();
    if (next === undefined) return Promise.reject(new Error('unexpected fetch call'));
    if (next instanceof Error) return Promise.reject(next);
    return Promise.resolve(typeof next === 'function' ? next(init?.signal) : next);
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

// The parsed JSON body of the nth call.
export function requestBody(fetchMock: ReturnType<typeof mockFetch>, call = 0): unknown {
  const init = fetchMock.mock.calls[call]?.[1];
  return JSON.parse(String(init?.body));
}
