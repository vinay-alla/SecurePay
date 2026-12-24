import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';

vi.mock('../services/api.js', () => ({ api: vi.fn(() => Promise.resolve({ count: 0, pendingIncoming: 0 })), initials: () => 'A' }));
vi.mock('../context/AuthContext.jsx', () => ({ useAuth: () => ({ user: { fullName: 'Asha', payId: 'asha@securepay' }, logout: vi.fn() }) }));
vi.mock('../context/Live.jsx', () => ({ useLive: vi.fn(), useLiveStatus: () => true }));
vi.mock('./DemoBanner.jsx', () => ({ DemoBanner: () => null }));

const { default: Layout } = await import('./Layout.jsx');
const { PreferencesProvider } = await import('../context/Preferences.jsx');

afterEach(cleanup);

describe('customer menu', () => {
  it('links to Beneficiaries', () => {
    render(<PreferencesProvider><MemoryRouter initialEntries={['/app']}><Layout /></MemoryRouter></PreferencesProvider>);
    const menu = screen.getByRole('navigation', { name: 'Main' });
    expect(within(menu).getByRole('link', { name: 'Beneficiaries' }).getAttribute('href')).toBe('/app/beneficiaries');
  });
});
