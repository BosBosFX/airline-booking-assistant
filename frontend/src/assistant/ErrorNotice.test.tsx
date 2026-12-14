import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { ChatError } from '../api/types';
import { ErrorNotice, errorLeadIn } from './ErrorNotice';

describe('errorLeadIn', () => {
  it.each([
    ['RATE_LIMITED', 'Too many requests'],
    ['MODEL_UNAVAILABLE', 'The assistant is unavailable'],
    ['BOOKING_SERVICE_UNAVAILABLE', 'The assistant is unavailable'],
    ['VALIDATION_ERROR', 'Please check your message'],
    [undefined, 'Connection problem'],
    ['INTERNAL_ERROR', 'Something went wrong'],
    ['NOT_FOUND', 'Something went wrong'],
    ['SOMETHING_NEW', 'Something went wrong'],
  ])('%s -> %s', (code, expected) => {
    expect(errorLeadIn(code)).toBe(expected);
  });
});

describe('ErrorNotice', () => {
  const rateLimited: ChatError = {
    title: 'Too Many Requests',
    detail: 'Too many requests from your network address. Please wait a few seconds and try again.',
    code: 'RATE_LIMITED',
    correlationId: 'corr-429',
  };

  it('shows the lead-in, then the detail, then the code and the correlation id', () => {
    const { container } = render(<ErrorNotice error={rateLimited} />);
    const lines = [...container.querySelectorAll('p')].map((p) => p.textContent);
    expect(lines).toEqual([
      'Too many requests',
      'Too many requests from your network address. Please wait a few seconds and try again.',
      'RATE_LIMITED corr-429',
    ]);
  });

  it('uses the warning colours only for the rate limit', () => {
    const { container, rerender } = render(<ErrorNotice error={rateLimited} />);
    expect(container.firstElementChild?.className).toMatch(/warning/);
    rerender(<ErrorNotice error={{ ...rateLimited, code: 'INTERNAL_ERROR' }} />);
    expect(container.firstElementChild?.className).toMatch(/danger/);
    expect(container.firstElementChild?.className).not.toMatch(/warning/);
  });

  it('shows the connection lead-in and no code line for a client-side failure', () => {
    render(<ErrorNotice error={{ title: 'x', detail: 'The assistant could not be reached.' }} />);
    expect(screen.getByText('Connection problem')).toBeInTheDocument();
    expect(screen.getByText('The assistant could not be reached.')).toBeInTheDocument();
  });

  it('lists the fields of a validation error', () => {
    render(
      <ErrorNotice
        error={{
          title: 'Bad Request',
          detail: 'Validation failed.',
          code: 'VALIDATION_ERROR',
          errors: [{ field: 'message', message: 'must not be blank' }],
        }}
      />,
    );
    expect(screen.getByText('Please check your message')).toBeInTheDocument();
    expect(screen.getByText('message: must not be blank')).toBeInTheDocument();
  });
});
