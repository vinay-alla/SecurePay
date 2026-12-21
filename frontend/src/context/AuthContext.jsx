import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import { api, session, signOut } from '../services/api.js';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  // The user is remembered across reloads; the access token is not, and is renewed from the refresh cookie on first use.
  const [user, setUser] = useState(() => session.user());

  // Session ended without "Sign out" here: refresh refused, revoked from another browser, or signed out in another tab.
  useEffect(() => {
    const stopListening = session.onEnded(() => setUser(null));
    return stopListening;
  }, []);
  useEffect(() => {
    const onStorage = (e) => { if (e.key === 'securepay.user' && !e.newValue) setUser(null); };
    window.addEventListener('storage', onStorage);
    return () => window.removeEventListener('storage', onStorage);
  }, []);

  /** Stores a session. Responses that only carry a 2FA challenge are passed through untouched. */
  const finish = useCallback((res) => {
    if (res?.token) {
      session.save(res.token, res.user);
      setUser(res.user);
    }
    return res;
  }, []);

  const login = useCallback(
    (email, password) => api('/auth/login', { method: 'POST', body: { email, password } }).then(finish),
    [finish],
  );

  const verifyLogin = useCallback(
    (challenge, code) => api('/auth/login/verify', { method: 'POST', body: { challenge, code } }).then(finish),
    [finish],
  );

  const register = useCallback(
    (fullName, email, password) =>
      api('/auth/register', { method: 'POST', body: { fullName, email, password } }).then(finish),
    [finish],
  );

  /** After profile edits: keep the stored copy of the user in sync. */
  const updateUser = useCallback((next) => {
    session.save(session.token(), next);
    setUser(next);
  }, []);

  /** Ends this browser's session on the server too, so the refresh cookie cannot be used again. */
  const logout = useCallback(async () => {
    await signOut();
    setUser(null);
  }, []);

  const value = useMemo(
    () => ({ user, isAdmin: user?.role === 'ADMIN', login, verifyLogin, register, logout, updateUser, finish }),
    [user, login, verifyLogin, register, logout, updateUser, finish],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export const useAuth = () => useContext(AuthContext);
