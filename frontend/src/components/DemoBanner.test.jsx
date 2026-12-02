import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';

vi.mock('../services/api.js', () => ({
  api: vi.fn(() => Promise.resolve({
    publicDemo: true,
    codesOnScreen: true,
    emailDelivery: 'none',
    nextResetAt: new Date(Date.now() + 90 * 60000).toISOString(),
    demoLogins: [{ label: 'Customer', email: 'demo@securepay.local', password: 'Demo@12345', pin: '2468' }],
  })),
}));

const { DemoBanner, DemoLogins, ShownCode } = await import('./DemoBanner.jsx');

afterEach(cleanup);

describe('public demo', () => {
  it('shows the banner with the time to the next reset', async () => {
    render(<DemoBanner />);
    expect((await screen.findByText(/Public demo/)).textContent).toContain('Public demo');
    expect(screen.getByText(/resets daily/).textContent).toMatch(/in 1 h (29|30) min/);
  });

  it('fills the sign-in form from a demo login', async () => {
    const onPick = vi.fn();
    render(<DemoLogins onPick={onPick} />);
    fireEvent.click(await screen.findByRole('button', { name: /Customer/ }));
    expect(onPick).toHaveBeenCalledWith(expect.objectContaining({ email: 'demo@securepay.local', pin: '2468' }));
  });

  it('only shows a code when the server could not email it', () => {
    const { container } = render(<ShownCode code={null} />);
    expect(container.textContent).toBe('');
    render(<ShownCode code="123456" what="sign-in code" />);
    expect(screen.getByText('123456')).toBeTruthy();
  });
});
