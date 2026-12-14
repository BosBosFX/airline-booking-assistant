// The destination cards come from this list; adding a city is one entry (docs/ui.md section 13.5).
// Cities and airports are real; every flight starts or ends at the Dubai hub (ADR 0013).
export interface Destination {
  city: string;
  country: string;
  airport: string;
}

export const DESTINATIONS: readonly Destination[] = [
  { city: 'London', country: 'United Kingdom', airport: 'LHR' },
  { city: 'Paris', country: 'France', airport: 'CDG' },
  { city: 'Frankfurt', country: 'Germany', airport: 'FRA' },
  { city: 'Cairo', country: 'Egypt', airport: 'CAI' },
  { city: 'Riyadh', country: 'Saudi Arabia', airport: 'RUH' },
  { city: 'Mumbai', country: 'India', airport: 'BOM' },
  { city: 'Delhi', country: 'India', airport: 'DEL' },
  { city: 'Bangkok', country: 'Thailand', airport: 'BKK' },
  { city: 'Singapore', country: 'Singapore', airport: 'SIN' },
  { city: 'Sydney', country: 'Australia', airport: 'SYD' },
  { city: 'New York', country: 'United States', airport: 'JFK' },
  { city: 'Johannesburg', country: 'South Africa', airport: 'JNB' },
];
