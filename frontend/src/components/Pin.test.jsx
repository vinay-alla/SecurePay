import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { PinPad } from './Pin.jsx';

afterEach(cleanup);

describe('PinPad', () => {
  it('repeats a scam warning where the customer approves the payment', () => {
    render(<PinPad amount="499" payee="Lucky Prize Desk" warning="Reported as a scammer by 2 customers." onPin={vi.fn()} onClose={vi.fn()} />);
    expect(screen.getByRole('alert').textContent).toContain('Reported as a scammer by 2 customers.');
  });

  it('shows no warning for an ordinary payment', () => {
    render(<PinPad amount="350" payee="Ravi Kumar" onPin={vi.fn()} onClose={vi.fn()} />);
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('submits the typed PIN and shows a wrong-PIN error so the customer can retry', async () => {
    const err = Object.assign(new Error('Wrong PIN. 2 attempt(s) left.'), { status: 400 });
    const onPin = vi.fn().mockRejectedValue(err);
    render(<PinPad amount="350" payee="Ravi Kumar" onPin={onPin} onClose={vi.fn()} />);
    for (const d of ['2', '4', '6', '8']) fireEvent.click(screen.getByRole('button', { name: d }));
    fireEvent.click(screen.getByRole('button', { name: 'Confirm PIN' }));
    expect(onPin).toHaveBeenCalledWith('2468');
    await waitFor(() => expect(screen.getByRole('alert').textContent).toContain('2 attempt(s) left'));
  });
});
