import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { api, onSessionLost, onSessionRenewed, refreshSession, setAccessToken } from '../api/client';
import type { SessionView, UserView } from '../api/types';

export type { UserView };

interface AuthValue {
  user: UserView | null;
  booting: boolean;
  login(email: string, password: string): Promise<UserView>;
  /** Signs in with a session the API already returned (invite acceptance). */
  adopt(session: SessionView): void;
  logout(): Promise<void>;
}

const AuthContext = createContext<AuthValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<UserView | null>(null);
  const [booting, setBooting] = useState(true);
  const queryClient = useQueryClient();

  useEffect(() => {
    let live = true;
    onSessionLost(() => {
      setAccessToken(null);
      setUser(null);
      queryClient.clear();
    });
    onSessionRenewed((s) => setUser(s.user));
    refreshSession().then(() => live && setBooting(false));
    return () => {
      live = false;
      onSessionLost(null);
      onSessionRenewed(null);
    };
  }, [queryClient]);

  const adopt = useCallback((s: SessionView) => {
    setAccessToken(s.accessToken);
    setUser(s.user);
  }, []);

  const login = useCallback(async (email: string, password: string) => {
    const s = await api<SessionView>('/api/auth/login', { method: 'POST', body: { email, password } });
    adopt(s);
    return s.user;
  }, [adopt]);

  const logout = useCallback(async () => {
    try {
      await api('/api/auth/logout', { method: 'POST' });
    } finally {
      setAccessToken(null);
      setUser(null);
      queryClient.clear();
    }
  }, [queryClient]);

  const value = useMemo(() => ({ user, booting, login, adopt, logout }), [user, booting, login, adopt, logout]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthValue {
  const v = useContext(AuthContext);
  if (!v) throw new Error('useAuth outside AuthProvider');
  return v;
}

/** Where a user lands after signing in. */
export function homeFor(user: UserView) {
  return user.isPlatform ? '/platform' : '/reviews/mine';
}
