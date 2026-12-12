import { SseParser } from './sse';
import type { ChatError, ChatRequest, ProblemDetail, SourceRef } from './types';

export interface StreamHandlers {
  onCorrelationId: (id: string) => void;
  onToken: (text: string) => void;
  onSources: (sources: SourceRef[]) => void;
  onDone: () => void;
  onError: (error: ChatError) => void;
}

const UNREACHABLE = 'The assistant could not be reached. Check that the stack is running.';
const CLOSED_EARLY = 'The connection closed before the reply was complete.';

export function toChatError(problem: ProblemDetail): ChatError {
  return {
    title: problem.title ?? 'Error',
    detail: problem.detail,
    code: problem.code,
    correlationId: problem.correlationId,
    errors: problem.errors,
  };
}

function clientError(detail: string): ChatError {
  return { title: 'Error', detail };
}

function isAbort(error: unknown, signal: AbortSignal): boolean {
  return signal.aborted || (error instanceof Error && error.name === 'AbortError');
}

function parseJson(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
}

// The only API call of the SPA. When the signal aborts it just returns: the caller already
// knows it asked for that and sets the message state itself.
export async function streamChat(
  request: ChatRequest,
  signal: AbortSignal,
  handlers: StreamHandlers,
): Promise<void> {
  let response: Response;
  try {
    response = await fetch('/api/chat/stream', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
      body: JSON.stringify(request),
      signal,
    });
  } catch (error) {
    if (!isAbort(error, signal)) handlers.onError(clientError(UNREACHABLE));
    return;
  }

  if (!response.ok) {
    try {
      handlers.onError(await readProblem(response));
    } catch (error) {
      if (!isAbort(error, signal)) handlers.onError(httpError(response.status));
    }
    return;
  }

  const correlationId = response.headers.get('X-Correlation-Id');
  if (correlationId) handlers.onCorrelationId(correlationId);

  if (!response.body) {
    handlers.onError(clientError(CLOSED_EARLY));
    return;
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  const parser = new SseParser();
  let finished = false;

  const handle = (event: string, data: string) => {
    if (event === 'token') {
      handlers.onToken(data);
    } else if (event === 'sources') {
      const sources = parseJson(data);
      if (Array.isArray(sources)) handlers.onSources(sources as SourceRef[]);
    } else if (event === 'done') {
      finished = true;
      handlers.onDone();
    } else if (event === 'error') {
      finished = true;
      const problem = parseJson(data);
      handlers.onError(
        problem && typeof problem === 'object'
          ? toChatError(problem as ProblemDetail)
          : clientError(CLOSED_EARLY),
      );
    }
    // Any other event name is ignored, so a newer server can add events.
  };

  try {
    while (!finished) {
      const { done, value } = await reader.read();
      if (done) break;
      // stream: true keeps a multi-byte character that is split between two chunks.
      for (const sse of parser.push(decoder.decode(value, { stream: true }))) {
        if (signal.aborted) return;
        handle(sse.event, sse.data);
        if (finished) break;
      }
    }
  } catch (error) {
    if (!isAbort(error, signal)) handlers.onError(clientError(CLOSED_EARLY));
    return;
  }

  if (finished) {
    // Nothing more is expected after done or error; release the connection.
    await reader.cancel().catch(() => undefined);
  } else if (!signal.aborted) {
    handlers.onError(clientError(CLOSED_EARLY));
  }
}

async function readProblem(response: Response): Promise<ChatError> {
  const contentType = response.headers.get('Content-Type') ?? '';
  // nginx answers with its own HTML page when the assistant is down.
  if (!contentType.includes('json')) return httpError(response.status);
  const problem: unknown = await response.json();
  if (!problem || typeof problem !== 'object') return httpError(response.status);
  return toChatError(problem as ProblemDetail);
}

function httpError(status: number): ChatError {
  return clientError(`The assistant could not be reached (HTTP ${status}).`);
}
