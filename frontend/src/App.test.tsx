import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { App } from './App';

describe('landing page', () => {
  it('says it is a fictional, independent demo, in the strip and the footer', () => {
    render(<App />);
    expect(
      screen.getAllByText(
        'Independent demo project, not affiliated with any airline. All flights, prices and bookings are fictional.',
      ),
    ).toHaveLength(2);
  });

  it('lists what to ask and the network', () => {
    render(<App />);
    expect(screen.getByRole('heading', { name: 'What you can ask' })).toBeInTheDocument();
    expect(screen.getByText(/Amsterdam, London, Paris/)).toBeInTheDocument();
  });
});
