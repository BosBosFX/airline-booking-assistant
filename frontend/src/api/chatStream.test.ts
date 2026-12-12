import { describe, expect, it, vi } from 'vitest';
import { streamChat } from './chatStream';
import type { StreamHandlers } from './chatStream';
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

function handlers() {
  const calls: string[] = [];
  const h: StreamHandlers = {
    onCorrelationId: vi.fn((id) => calls.push(`id:${id}`)),
    onToken: vi.fn((t) => calls.push(`token:${t}`)),
    onSources: vi.fn((s) => calls.push(`sources:${s.length}`)),
    onDone: vi.fn(() => calls.push('done')),
    onError: vi.fn((e) => calls.push(`error:${e.detail}`)),
  };
  return { h, calls };
}

const request = { conversationId: '6f1c2a9e-3b4d-4c8e-9f20-7a1b2c3d4e5f', message: 'Hi' };

describe('streamChat', () => {
  it('posts the JSON body to a relative URL and reports the events in order', async () => {
    const fetchMock = mockFetch(
      sseResponse(
        [token('Hello'), token(' there'), sources([{ source: 'a.md', title: 'A', section: 'S' }]), done()],
        { headers: { 'X-Correlation-Id': 'abc-1' } },
      ),
    );
    const { h, calls } = handlers();

    await streamChat(request, new AbortController().signal, h);

    expect(calls).toEqual(['id:abc-1', 'token:Hello', 'token: there', 'sources:1', 'done']);
    expect(fetchMock.mock.calls[0]?.[0]).toBe('/api/chat/stream');
    const init = fetchMock.mock.calls[0]?.[1];
    expect(init?.method).toBe('POST');
    expect(init?.headers).toMatchObject({ Accept: 'text/event-stream' });
    expect(requestBody(fetchMock)).toEqual(request);
  });

  it('keeps a multi-byte character that is split between two chunks', async () => {
    const bytes = new TextEncoder().encode(token('price: 5 €'));
    // The euro sign is three bytes; cut the stream in the middle of it.
    const cut = bytes.indexOf(0xe2) + 1;
    mockFetch(sseResponse([bytes.slice(0, cut), bytes.slice(cut), done()]));
    const { h, calls } = handlers();

    await streamChat(request, new AbortController().signal, h);

    expect(calls).toEqual(['token:price: 5 €', 'done']);
  });

  it('ignores an unknown event', async () => {
    mockFetch(sseResponse(['event:future\ndata: x\n\n', token('a'), done()]));
    const { h, calls } = handlers();
    await streamChat(request, new AbortController().signal, h);
    expect(calls).toEqual(['token:a', 'done']);
  });

  it('turns an error event into an error with the problem fields', async () => {
    mockFetch(
      sseResponse([
        token('Let me check'),
        errorEvent({ title: 'Bad Gateway', status: 502, detail: 'Model down', code: 'MODEL_UNAVAILABLE', correlationId: 'c-9' }),
      ]),
    );
    const { h } = handlers();
    await streamChat(request, new AbortController().signal, h);
    expect(h.onError).toHaveBeenCalledWith(
      expect.objectContaining({ detail: 'Model down', code: 'MODEL_UNAVAILABLE', correlationId: 'c-9' }),
    );
    expect(h.onDone).not.toHaveBeenCalled();
  });

  it('reports a stream that closes without done or error', async () => {
    mockFetch(sseResponse([token('half')]));
    const { h } = handlers();
    await streamChat(request, new AbortController().signal, h);
    expect(h.onError).toHaveBeenCalledWith(
      expect.objectContaining({ detail: 'The connection closed before the reply was complete.' }),
    );
  });

  it('reports a problem+json response before the stream', async () => {
    mockFetch(
      problemResponse(503, {
        title: 'Service Unavailable',
        status: 503,
        detail: 'The booking service is not available.',
        code: 'BOOKING_SERVICE_UNAVAILABLE',
        correlationId: 'c-2',
      }),
    );
    const { h } = handlers();
    await streamChat(request, new AbortController().signal, h);
    expect(h.onError).toHaveBeenCalledWith(
      expect.objectContaining({ code: 'BOOKING_SERVICE_UNAVAILABLE', correlationId: 'c-2' }),
    );
  });

  it('uses a generic text for a non-JSON error body such as the nginx 502 page', async () => {
    mockFetch(new Response('<html>502 Bad Gateway</html>', { status: 502, headers: { 'Content-Type': 'text/html' } }));
    const { h } = handlers();
    await streamChat(request, new AbortController().signal, h);
    expect(h.onError).toHaveBeenCalledWith(
      expect.objectContaining({ detail: 'The assistant could not be reached (HTTP 502).' }),
    );
  });

  it('uses a generic text when fetch itself fails', async () => {
    mockFetch(new TypeError('Failed to fetch'));
    const { h } = handlers();
    await streamChat(request, new AbortController().signal, h);
    expect(h.onError).toHaveBeenCalledWith(
      expect.objectContaining({ detail: 'The assistant could not be reached. Check that the stack is running.' }),
    );
  });

  it('is silent when the request is aborted', async () => {
    const controller = new AbortController();
    mockFetch((signal) => sseResponse([token('a')], { stayOpen: true, signal }));
    const { h } = handlers();
    const running = streamChat(request, controller.signal, h);
    await vi.waitFor(() => expect(h.onToken).toHaveBeenCalled());
    controller.abort();
    await running;
    expect(h.onError).not.toHaveBeenCalled();
    expect(h.onDone).not.toHaveBeenCalled();
  });
});
