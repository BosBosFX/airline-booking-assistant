// Texts that a call to action puts in the widget's textarea. They never send anything: the user
// can edit them and press Send (docs/ui.md section 13.6). The first two equal the first two
// starters inside the widget (assistant/starters.ts); a test keeps them in step.
export interface HeroSuggestion {
  label: string;
  prefill: string;
}

export const HERO_SUGGESTIONS: readonly HeroSuggestion[] = [
  { label: 'Find a flight', prefill: 'Find flights from Dubai to London tomorrow' },
  { label: 'Baggage allowance', prefill: 'How many cabin bags can I bring?' },
  { label: 'Contact support', prefill: 'I need help from a person.' },
];

// No date: the assistant asks for it, so the card is true whatever the schedule is.
export function destinationPrefill(city: string): string {
  return `Find flights from Dubai to ${city}`;
}
