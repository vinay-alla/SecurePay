import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { api } from './api.js';
import { addPasskey, signInWithPasskey, toBase64url, toBytes } from './passkeys.js';

vi.mock('./api.js', () => ({ api: vi.fn() }));

const buffer = (...bytes) => new Uint8Array(bytes).buffer;
const browser = { create: vi.fn(), get: vi.fn() };

beforeEach(() => vi.stubGlobal('navigator', { credentials: browser }));
afterEach(() => { vi.unstubAllGlobals(); vi.resetAllMocks(); });

test('base64url survives the round trip, including the characters that differ from base64', () => {
  expect(toBase64url(buffer(251, 255, 254, 0))).toBe('-__-AA');
  expect([...toBytes('-__-AA')]).toEqual([251, 255, 254, 0]);
});

test('sign-in hands the browser bytes and sends its answer back as text', async () => {
  api.mockResolvedValueOnce({ ceremony: 'c1', publicKey: { challenge: 'AQID', rpId: 'localhost' } }).mockResolvedValueOnce({ token: 't' });
  browser.get.mockResolvedValue({
    id: 'key', type: 'public-key', getClientExtensionResults: () => ({}),
    response: { clientDataJSON: buffer(1), authenticatorData: buffer(2), signature: buffer(3), userHandle: buffer(4) },
  });

  expect(await signInWithPasskey()).toEqual({ token: 't' });
  expect([...browser.get.mock.calls[0][0].publicKey.challenge]).toEqual([1, 2, 3]);
  expect(api).toHaveBeenLastCalledWith('/auth/login/passkey', { method: 'POST', body: { ceremony: 'c1', credential: {
    id: 'key', type: 'public-key', clientExtensionResults: {},
    response: { clientDataJSON: 'AQ', authenticatorData: 'Ag', signature: 'Aw', userHandle: 'BA' },
  } } });
});

test('closing the browser dialog is not an error; a device that already has a passkey gets plain words', async () => {
  api.mockResolvedValue({ ceremony: 'c', publicKey: { challenge: 'AQID', user: { id: 'BA' }, excludeCredentials: [{ id: 'BQ', type: 'public-key' }] } });
  browser.create.mockRejectedValueOnce(new DOMException('cancelled', 'NotAllowedError'));
  expect(await addPasskey('pw', 'Phone')).toBeNull();
  expect(api).toHaveBeenCalledTimes(1);

  browser.create.mockRejectedValueOnce(new DOMException('exists', 'InvalidStateError'));
  await expect(addPasskey('pw', 'Phone')).rejects.toThrow('already has a passkey');
  expect([...browser.create.mock.calls[1][0].publicKey.excludeCredentials[0].id]).toEqual([5]);
});
