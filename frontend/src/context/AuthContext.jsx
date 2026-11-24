import { createContext, useCallback, useContext, useMemo, useState } from 'react';
import { api, session } from '../services/api.js';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const [user, setUser] = useState(() => (session.token() ? session.user() : null));

  const finish = useCallback((res) => {
    session.save(res.token, res.user);
    setUser(res.user);
    return res;
  }, []);

  const login = useCallback(
    (email, password) => api('/auth/login', { method: 'POST', body: { email, password } }).then(finish),
    [finish],
  );

  const register = useCallback(
    (fullName, email, password) =>
      api('/auth/register', { method: 'POST', body: { fullName, email, password } }).then(finish),
    [finish],
  );

  const logout = useCallback(() => {
    session.clear();
    setUser(null);
  }, []);

  const value = useMemo(
    () => ({ user, isAdmin: user?.role === 'ADMIN', login, register, logout }),
    [user, login, register, logout],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export const useAuth = () => useContext(AuthContext);
