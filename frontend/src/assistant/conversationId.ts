// The only thing the SPA stores: one conversation id. Messages are never stored.
const KEY = 'aurora.conversationId';

// Same shape the server accepts (ChatRequest.conversationId).
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface StoredConversation {
  id: string;
  // True when the id came from storage, so the server may still hold earlier messages.
  restored: boolean;
}

export function loadConversation(): StoredConversation {
  const stored = localStorage.getItem(KEY);
  if (stored !== null && UUID.test(stored)) return { id: stored, restored: true };
  return { id: createConversationId(), restored: false };
}

export function createConversationId(): string {
  const id = crypto.randomUUID();
  localStorage.setItem(KEY, id);
  return id;
}
