import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';

vi.mock('../../services/api.js', async (original) => ({
  ...(await original()),
  api: vi.fn(async (path) => (path === '/support/assistant' ? { answer: 'Your balance is fine.', suggestions: [] } : [])),
}));
vi.mock('../../context/Feedback.jsx', () => ({ useFeedback: () => ({ toast: vi.fn() }) }));
vi.mock('../../context/Live.jsx', () => ({ useLive: () => {} }));
vi.mock('../../context/Preferences.jsx', () => ({ useT: () => (key) => key }));
const { default: Support } = await import('./Support.jsx');

// Recent Chrome versions return a Promise here; React must not mistake it for an effect's cleanup function.
beforeEach(() => { Element.prototype.scrollIntoView = vi.fn(() => Promise.resolve()); });
afterEach(() => { cleanup(); delete Element.prototype.scrollIntoView; });

it('survives asking the assistant a question and then leaving the page', async () => {
  const { unmount } = render(<MemoryRouter><Support /></MemoryRouter>);
  fireEvent.change(screen.getByLabelText('Question'), { target: { value: 'What is my balance?' } });
  fireEvent.click(screen.getByRole('button', { name: 'Ask' }));
  expect(await screen.findByText('Your balance is fine.')).toBeTruthy();
  expect(() => unmount()).not.toThrow();
});
