import { useCallback, useEffect, useRef, useState } from 'react';
import { streamChat } from '../api/chatStream';
import type { ChatError, SourceRef } from '../api/types';
import { createConversationId, loadConversation } from './conversationId';

export type MessageStatus = 'streaming' | 'done' | 'error' | 'aborted';
export type ChatStatus = 'idle' | 'streaming';

export interface ChatMessage {
  id: string;
  role: 'user' | 'assistant';
  // For an assistant message this is the raw text as streamed (the Markdown source).
  text: string;
  status: MessageStatus;
  sources: SourceRef[];
  correlationId?: string;
  error?: ChatError;
}

// The only owner of chat state. Messages live in React state only.
export function useChat() {
  // The initialiser stores a new id in localStorage. Under StrictMode React calls it twice
  // (the second call reads that stored id as "restored") but keeps the first result, so
  // `restored` stays false for a new visitor (tested in AssistantWidget.test.tsx).
  const [conversation, setConversation] = useState(loadConversation);
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [status, setStatus] = useState<ChatStatus>('idle');
  // The controller of the request in flight; null when idle. A ref (not state) so that a
  // second Enter in the same tick still sees the request that was just started.
  const controllerRef = useRef<AbortController | null>(null);
  const nextId = useRef(0);

  // Leaving the page cancels the stream. Closing the widget does not.
  useEffect(() => {
    const abort = () => controllerRef.current?.abort();
    window.addEventListener('pagehide', abort);
    return () => window.removeEventListener('pagehide', abort);
  }, []);

  const send = useCallback(
    async (text: string) => {
      if (controllerRef.current !== null || text.trim() === '') return;

      const controller = new AbortController();
      controllerRef.current = controller;
      const userId = `m${nextId.current++}`;
      const assistantId = `m${nextId.current++}`;
      setStatus('streaming');
      setMessages((prev) => [
        ...prev,
        { id: userId, role: 'user', text, status: 'done', sources: [] },
        { id: assistantId, role: 'assistant', text: '', status: 'streaming', sources: [] },
      ]);

      const update = (change: (message: ChatMessage) => ChatMessage) =>
        setMessages((prev) => prev.map((m) => (m.id === assistantId ? change(m) : m)));

      await streamChat({ conversationId: conversation.id, message: text }, controller.signal, {
        onCorrelationId: (id) => update((m) => ({ ...m, correlationId: id })),
        onToken: (token) => update((m) => ({ ...m, text: m.text + token })),
        onSources: (sources) => update((m) => ({ ...m, sources })),
        onDone: () => update((m) => ({ ...m, status: 'done' })),
        onError: (error) =>
          update((m) => ({
            ...m,
            status: 'error',
            error,
            correlationId: m.correlationId ?? error.correlationId,
          })),
      });

      // After stop() or newConversation() another request may already own the ref.
      if (controllerRef.current === controller) {
        controllerRef.current = null;
        setStatus('idle');
      }
    },
    [conversation.id],
  );

  const stop = useCallback(() => {
    controllerRef.current?.abort();
    controllerRef.current = null;
    setStatus('idle');
    setMessages((prev) =>
      prev.map((m) => (m.status === 'streaming' ? { ...m, status: 'aborted' } : m)),
    );
  }, []);

  const newConversation = useCallback(() => {
    controllerRef.current?.abort();
    controllerRef.current = null;
    setStatus('idle');
    setMessages([]);
    setConversation({ id: createConversationId(), restored: false });
  }, []);

  return { messages, status, restored: conversation.restored, send, stop, newConversation };
}
