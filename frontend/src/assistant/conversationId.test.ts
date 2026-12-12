import { describe, expect, it } from 'vitest';
import { createConversationId, loadConversation } from './conversationId';

const KEY = 'aurora.conversationId';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

describe('conversationId', () => {
  it('creates and stores an id when none is stored', () => {
    const result = loadConversation();
    expect(result.id).toMatch(UUID);
    expect(result.restored).toBe(false);
    expect(localStorage.getItem(KEY)).toBe(result.id);
  });

  it('reuses a valid stored id', () => {
    localStorage.setItem(KEY, '6f1c2a9e-3b4d-4c8e-9f20-7a1b2c3d4e5f');
    expect(loadConversation()).toEqual({ id: '6f1c2a9e-3b4d-4c8e-9f20-7a1b2c3d4e5f', restored: true });
  });

  it('replaces an invalid stored value', () => {
    localStorage.setItem(KEY, 'not-a-uuid');
    const result = loadConversation();
    expect(result.id).toMatch(UUID);
    expect(result.restored).toBe(false);
    expect(localStorage.getItem(KEY)).toBe(result.id);
  });

  it('creates a different id each time it is asked for a new one', () => {
    const first = loadConversation().id;
    const second = createConversationId();
    expect(second).not.toBe(first);
    expect(localStorage.getItem(KEY)).toBe(second);
  });
});
