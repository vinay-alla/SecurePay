import { createContext, useCallback, useContext, useMemo, useState } from 'react';
import { api, session } from '../services/api.js';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const [user, setUser] = useState(() => (session.token() ? session.user() : null));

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
    const token = session.token();
    if (token) session.save(token, next);
    setUser(next);
  }, []);

  const logout = useCallback(() => {
    session.clear();
    setUser(null);
  }, []);

  const value = useMemo(
    () => ({ user, isAdmin: user?.role === 'ADMIN', login, verifyLogin, register, logout, updateUser, finish }),
    [user, login, verifyLogin, register, logout, updateUser, finish],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export const useAuth = () => useContext(AuthContext);
