import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';

vi.mock('../../services/api.js', async (original) => ({ ...(await original()), api: vi.fn(), download: vi.fn() }));
const { api, download } = await import('../../services/api.js');
const { default: MlMonitoring } = await import('./MlMonitoring.jsx');

const status = (confirmedFraud, falsePositives) => ({
  serviceStatus: 'DISABLED', enabled: false, model: null,
  analystFeedback: { confirmedFraud, falsePositives, holdPrecision: null },
});

beforeEach(() => { download.mockReset(); });
afterEach(cleanup);

it('downloads the analysts\' decisions as training data', async () => {
  api.mockResolvedValue(status(2, 1));
  render(<MlMonitoring />);
  fireEvent.click(await screen.findByRole('button', { name: 'Download decisions' }));
  await waitFor(() => expect(download).toHaveBeenCalledWith('/admin/ml/training-data', 'analyst_feedback.csv'));
});

it('says why when the download fails', async () => {
  api.mockResolvedValue(status(1, 0));
  download.mockRejectedValue(new Error('SecurePay is not answering right now.'));
  render(<MlMonitoring />);
  fireEvent.click(await screen.findByRole('button', { name: 'Download decisions' }));
  expect(await screen.findByText('SecurePay is not answering right now.')).toBeTruthy();
});

it('has nothing to download before the first decision', async () => {
  api.mockResolvedValue(status(0, 0));
  render(<MlMonitoring />);
  expect((await screen.findByRole('button', { name: 'Download decisions' })).disabled).toBe(true);
});
