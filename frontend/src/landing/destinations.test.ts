import { describe, expect, it } from 'vitest';
import { STARTERS } from '../assistant/starters';
import { CAPABILITIES } from './capabilities';
import { DESTINATIONS } from './destinations';
import { destinationPrefill, HERO_SUGGESTIONS } from './prefills';

describe('destinations data', () => {
  it('lists the 12 spokes of the Dubai hub, each with a city, a country and an airport code', () => {
    expect(DESTINATIONS.map((d) => d.airport)).toEqual([
      'LHR', 'CDG', 'FRA', 'CAI', 'RUH', 'BOM', 'DEL', 'BKK', 'SIN', 'SYD', 'JFK', 'JNB',
    ]);
    for (const d of DESTINATIONS) {
      expect(d.city).not.toBe('');
      expect(d.country).not.toBe('');
      expect(d.airport).toMatch(/^[A-Z]{3}$/);
    }
  });

  it('has no Dubai entry (it is the hub) and no duplicate airport', () => {
    const codes = DESTINATIONS.map((d) => d.airport);
    expect(codes).not.toContain('DXB');
    expect(new Set(codes).size).toBe(codes.length);
  });

  it('builds the prefill without a date, so it is true whatever the schedule is', () => {
    expect(destinationPrefill('Sydney')).toBe('Find flights from Dubai to Sydney');
  });
});

describe('prefill texts', () => {
  it('keep the first two hero suggestions equal to the first two starters in the widget', () => {
    expect(HERO_SUGGESTIONS[0]?.prefill).toBe(STARTERS[0]);
    expect(HERO_SUGGESTIONS[1]?.prefill).toBe(STARTERS[1]);
  });

  it('give every capability an id, an action label and a text to ask', () => {
    expect(new Set(CAPABILITIES.map((c) => c.id)).size).toBe(CAPABILITIES.length);
    for (const c of CAPABILITIES) {
      expect(c.action).not.toBe('');
      expect(c.prefill).not.toBe('');
    }
  });
});
