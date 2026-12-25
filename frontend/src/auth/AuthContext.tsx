import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';

export interface UserView {
  id: string;
  name: string;
  email: string;
  companyId: string | null;
  isAdmin: boolean;
  isPlatform: boolean;
}

interface AuthState {
  user: UserView | null;
  booting: boolean;
}

const AuthContext = createContext<AuthState>({ user: null, booting: true });

export function AuthProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<AuthState>({ user: null, booting: true });
  useEffect(() => {
    let live = true;
    fetch(new URL('/api/auth/refresh', window.location.origin), { method: 'POST', credentials: 'include' })
      .then(async (r) => (r.ok ? ((await r.json()) as { user: UserView }).user : null))
      .catch(() => null)
      .then((user) => live && setState({ user, booting: false }));
    return () => {
      live = false;
    };
  }, []);
  return <AuthContext.Provider value={state}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  return useContext(AuthContext);
}
