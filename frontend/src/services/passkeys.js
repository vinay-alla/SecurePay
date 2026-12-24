// Passkeys (WebAuthn): turns the server's options into what the browser wants, and the browser's answer back into JSON.

import { api } from './api.js';

export const passkeysSupported = () => typeof window !== 'undefined' && Boolean(window.PublicKeyCredential && navigator.credentials);

export function toBytes(base64url) {
  const text = atob(base64url.replace(/-/g, '+').replace(/_/g, '/'));
  return Uint8Array.from(text, (c) => c.charCodeAt(0));
}

export function toBase64url(buffer) {
  const text = Array.from(new Uint8Array(buffer), (b) => String.fromCharCode(b)).join('');
  return btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

const withIds = (list) => (list || []).map((c) => ({ ...c, id: toBytes(c.id) }));

function answer(credential) {
  const { response } = credential;
  const fields = ['clientDataJSON', 'attestationObject', 'authenticatorData', 'signature', 'userHandle'];
  return {
    id: credential.id,
    type: credential.type,
    clientExtensionResults: credential.getClientExtensionResults(),
    response: Object.fromEntries(fields.filter((f) => response[f]).map((f) => [f, toBase64url(response[f])])),
  };
}

/** The person closing the browser's dialog is not an error worth showing; other failures get plain words. */
function explain(err) {
  if (err.name === 'NotAllowedError' || err.name === 'AbortError') return null;
  if (err.name === 'InvalidStateError') return new Error('This device already has a passkey for your account.');
  if (err.name === 'SecurityError') return new Error('Passkeys do not work on this address. Open SecurePay at its usual address.');
  return err;
}

async function ask(call) {
  try {
    return answer(await call());
  } catch (err) {
    const shown = explain(err);
    if (shown) throw shown;
    return null;
  }
}

/** Adds a passkey to the signed-in account. Null when the person cancelled. */
export async function addPasskey(password, label) {
  const { ceremony, publicKey } = await api('/auth/passkeys/options', { method: 'POST', body: { password } });
  const credential = await ask(() => navigator.credentials.create({
    publicKey: {
      ...publicKey,
      challenge: toBytes(publicKey.challenge),
      user: { ...publicKey.user, id: toBytes(publicKey.user.id) },
      excludeCredentials: withIds(publicKey.excludeCredentials),
    },
  }));
  return credential && api('/auth/passkeys', { method: 'POST', body: { ceremony, label, credential } });
}

/** The server's sign-in answer (token and user). Null when the person cancelled. */
export async function signInWithPasskey() {
  const { ceremony, publicKey } = await api('/auth/login/passkey/options', { method: 'POST' });
  const credential = await ask(() => navigator.credentials.get({
    publicKey: { ...publicKey, challenge: toBytes(publicKey.challenge), allowCredentials: withIds(publicKey.allowCredentials) },
  }));
  return credential && api('/auth/login/passkey', { method: 'POST', body: { ceremony, credential } });
}
