import { describe, expect, it } from 'vitest';
import { parsePayload } from './QrPay.jsx';

// QR codes come from the outside world, so parsing must reject anything that is not a clean SecurePay code.
describe('parsePayload', () => {
  it('reads a Pay ID code with amount and note', () => {
    expect(parsePayload('securepay://pay?pa=asha@securepay&name=Asha&amount=250.00&note=Lunch')).toEqual({
      to: 'asha@securepay', name: 'Asha', amount: '250.00', note: 'Lunch',
    });
  });

  it('reads an older account-number code', () => {
    expect(parsePayload('securepay://pay?to=sp0123456789').to).toBe('SP0123456789');
  });

  it('drops a malformed amount instead of guessing', () => {
    expect(parsePayload('securepay://pay?pa=asha@securepay&amount=1e9').amount).toBe('');
    expect(parsePayload('securepay://pay?pa=asha@securepay&amount=-5').amount).toBe('');
  });

  it('rejects codes from other apps, websites and fake handles', () => {
    expect(parsePayload('https://evil.example/pay?pa=asha@securepay')).toBeNull();
    expect(parsePayload('securepay://pay?pa=asha@evilbank')).toBeNull();
    expect(parsePayload('securepay://pay?to=SP123')).toBeNull();
    expect(parsePayload('not a url')).toBeNull();
  });

  it('truncates very long notes', () => {
    expect(parsePayload(`securepay://pay?pa=asha@securepay&note=${'x'.repeat(500)}`).note).toHaveLength(120);
  });
});
