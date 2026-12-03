import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { api } from '../api';
import { useAuth } from '../auth';
import { errorText } from '../format';

interface AuthOptions {
  google: { clientId: string } | null;
}

/** Bridge offered by the Android app (parent mode). Google forbids its sign-in page inside a WebView. */
interface NativeApp {
  googleSignIn?: (clientId: string) => void;
}
const nativeApp = (): NativeApp | undefined => (window as any).FamilyGuardApp;

let optionsPromise: Promise<AuthOptions> | null = null;
const loadOptions = () => (optionsPromise ??= api<AuthOptions>('GET', '/v1/auth/options').catch(() => ({ google: null })));

let gisPromise: Promise<void> | null = null;
function loadGoogleScript(): Promise<void> {
  gisPromise ??= new Promise<void>((resolve, reject) => {
    const s = document.createElement('script');
    s.src = 'https://accounts.google.com/gsi/client';
    s.async = true;
    s.onload = () => resolve();
    s.onerror = () => {
      gisPromise = null;
      reject(new Error('gis'));
    };
    document.head.appendChild(s);
  });
  return gisPromise;
}

/**
 * "Continue with Google". Shown only when the server has a Google client ID.
 * In a normal browser it uses Google's own button; inside the Android app it asks the phone's
 * Google account picker (native), which hands back the same kind of ID token.
 */
export default function GoogleButton() {
  const { t, i18n } = useTranslation();
  const { googleLogin } = useAuth();
  const [clientId, setClientId] = useState<string | null>(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const holder = useRef<HTMLDivElement>(null);
  const native = nativeApp();
  const inApp = !!native;
  const nativeCapable = !!native?.googleSignIn;

  const finish = async (credential: string) => {
    setBusy(true);
    setError('');
    try {
      await googleLogin(credential);
    } catch (err) {
      setError(errorText(err));
      setBusy(false);
    }
  };

  useEffect(() => {
    let alive = true;
    loadOptions().then((o) => alive && setClientId(o.google?.clientId ?? null));
    return () => {
      alive = false;
    };
  }, []);

  // Native result callback (Android app).
  useEffect(() => {
    (window as any).fgGoogleResult = (credential: string | null, code?: string) => {
      if (credential) void finish(credential);
      else if (code && code !== 'CANCELLED') setError(errorText({ code }));
      setBusy(false);
    };
    return () => {
      delete (window as any).fgGoogleResult;
    };
  });

  // Google's web button (normal browsers only).
  useEffect(() => {
    if (!clientId || inApp || !holder.current) return;
    let alive = true;
    loadGoogleScript()
      .then(() => {
        const g = (window as any).google?.accounts?.id;
        if (!alive || !g || !holder.current) return;
        g.initialize({ client_id: clientId, callback: (r: { credential?: string }) => r.credential && void finish(r.credential) });
        holder.current.innerHTML = '';
        g.renderButton(holder.current, {
          theme: 'outline',
          size: 'large',
          shape: 'pill',
          text: 'continue_with',
          locale: i18n.language,
          width: Math.min(holder.current.offsetWidth || 360, 400),
        });
      })
      .catch(() => alive && setError(t('errors.NETWORK')));
    return () => {
      alive = false;
    };
  }, [clientId, inApp, i18n.language]);

  if (!clientId || (inApp && !nativeCapable)) return null;

  return (
    <div className="google-signin">
      {inApp ? (
        <button
          type="button"
          className="btn block google-native"
          disabled={busy}
          onClick={() => {
            setBusy(true);
            setError('');
            native!.googleSignIn!(clientId);
          }}
        >
          <img src="/google-g.svg" alt="" width={20} height={20} />
          {busy ? t('common.loading') : t('auth.google')}
        </button>
      ) : (
        <div ref={holder} className="google-web" />
      )}
      {busy && !inApp && <p className="center muted">{t('common.loading')}</p>}
      {error && <div className="alert error">{error}</div>}
      <div className="or-divider">
        <span>{t('auth.or')}</span>
      </div>
    </div>
  );
}
