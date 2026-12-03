import { createContext, ReactNode, useCallback, useContext, useEffect, useState } from 'react';
import { api, Me, setSignedOutHandler, tokens } from './api';
import i18n, { applyLanguage } from './i18n';

interface AuthState {
  me: Me | null;
  loading: boolean;
  login(email: string, password: string): Promise<void>;
  googleLogin(credential: string): Promise<void>;
  register(input: { email: string; password: string; displayName: string; locale: 'ar' | 'en' }): Promise<void>;
  logout(): Promise<void>;
  reload(): Promise<void>;
}

const Ctx = createContext<AuthState>(null as any);
export const useAuth = () => useContext(Ctx);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [me, setMe] = useState<Me | null>(null);
  const [loading, setLoading] = useState(true);

  const reload = useCallback(async () => {
    if (!tokens.access) {
      setMe(null);
      return;
    }
    try {
      setMe(await api<Me>('GET', '/v1/me'));
    } catch {
      setMe(null);
    }
  }, []);

  useEffect(() => {
    setSignedOutHandler(() => setMe(null));
    reload().finally(() => setLoading(false));
  }, [reload]);

  const value: AuthState = {
    me,
    loading,
    reload,
    async login(email, password) {
      tokens.set(await api('POST', '/v1/auth/login', { email, password }));
      await reload();
    },
    async googleLogin(credential) {
      tokens.set(await api('POST', '/v1/auth/google', { credential, locale: i18n.language === 'en' ? 'en' : 'ar' }));
      await reload();
    },
    async register(input) {
      tokens.set(await api('POST', '/v1/auth/register', input));
      applyLanguage(input.locale);
      await reload();
    },
    async logout() {
      const refreshToken = tokens.refresh;
      if (refreshToken) await api('POST', '/v1/auth/logout', { refreshToken }).catch(() => undefined);
      tokens.clear();
      setMe(null);
    },
  };
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}
