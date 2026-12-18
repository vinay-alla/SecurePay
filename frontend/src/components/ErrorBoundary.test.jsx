import { afterEach, expect, it, vi } from 'vitest';
import { cleanup, render, screen } from '@testing-library/react';
import ErrorBoundary from './ErrorBoundary.jsx';

afterEach(() => { cleanup(); vi.restoreAllMocks(); });

it('shows a message and a reload button instead of a blank screen when a page crashes', () => {
  vi.spyOn(console, 'error').mockImplementation(() => {});
  const Broken = () => { throw new Error('boom'); };
  render(<ErrorBoundary><Broken /></ErrorBoundary>);
  expect(screen.getByRole('alert').textContent).toContain('This page stopped working');
  expect(screen.getByRole('button', { name: 'Reload' })).toBeTruthy();
});
