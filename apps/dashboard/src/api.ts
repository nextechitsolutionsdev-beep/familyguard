/** Thin API client: adds the access token, refreshes it once on 401, and normalizes errors. */

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message?: string,
  ) {
    super(message ?? code);
  }
}

const ACCESS = 'fg.access';
const REFRESH = 'fg.refresh';

export const tokens = {
  get access() {
    return localStorage.getItem(ACCESS);
  },
  get refresh() {
    return localStorage.getItem(REFRESH);
  },
  set(t: { accessToken: string; refreshToken: string }) {
    localStorage.setItem(ACCESS, t.accessToken);
    localStorage.setItem(REFRESH, t.refreshToken);
  },
  clear() {
    localStorage.removeItem(ACCESS);
    localStorage.removeItem(REFRESH);
  },
};

let onSignedOut: () => void = () => undefined;
export const setSignedOutHandler = (fn: () => void) => (onSignedOut = fn);

let refreshing: Promise<boolean> | null = null;
async function tryRefresh(): Promise<boolean> {
  const refreshToken = tokens.refresh;
  if (!refreshToken) return false;
  refreshing ??= fetch('/v1/auth/refresh', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ refreshToken }),
  })
    .then(async (r) => {
      if (!r.ok) return false;
      tokens.set(await r.json());
      return true;
    })
    .catch(() => false)
    .finally(() => (refreshing = null));
  return refreshing;
}

export async function api<T = any>(method: string, path: string, body?: unknown, retry = true): Promise<T> {
  let res: Response;
  try {
    res = await fetch(path, {
      method,
      headers: {
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(tokens.access ? { Authorization: `Bearer ${tokens.access}` } : {}),
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  } catch {
    throw new ApiError(0, 'NETWORK');
  }
  if (res.status === 401 && retry && !path.startsWith('/v1/auth/')) {
    if (await tryRefresh()) return api<T>(method, path, body, false);
    tokens.clear();
    onSignedOut();
  }
  if (res.status === 204) return undefined as T;
  const data = await res.json().catch(() => null);
  if (!res.ok) throw new ApiError(res.status, data?.error?.code ?? 'UNKNOWN', data?.error?.message);
  return data as T;
}

// ---- Types returned by the backend (kept in sync with apps/backend) ----

export interface Me {
  id: string;
  email: string;
  displayName: string;
  locale: 'ar' | 'en';
  isAdmin?: boolean;
  families: { id: string; name: string; role: string }[];
}

export interface ChildSummary {
  id: string;
  name: string;
  googleEmail: string | null;
  birthYear: number | null;
  timezone: string;
  avatarColor: string;
  policyVersion: number;
  offlineAlertMinutes: number;
  deviceCount: number;
  onlineCount: number;
  lastSeenAt: string | null;
  today: { screenSeconds: number; dataBytes: number };
  controls: {
    internetPaused: boolean;
    internetPausedUntil: string | null;
    devicePaused: boolean;
    devicePausedUntil: string | null;
    dailyQuotaMb: number | null;
  };
}

export interface Device {
  id: string;
  model: string | null;
  manufacturer: string | null;
  osVersion: string | null;
  appVersion: string | null;
  mode: 'standard' | 'protected';
  online: boolean;
  offlineReason: 'shutdown' | 'battery' | 'unknown' | null;
  battery: { level: number; charging: boolean } | null;
  uninstallProtection: boolean | null;
  lastBootAt: string | null;
  lastSeenAt: string | null;
  permissions: Record<string, boolean>;
  vpnActive: boolean | null;
  policyUpToDate: boolean;
}

export type RuleAction = 'allow' | 'block' | 'limit' | 'always_allow';

export interface AppItem {
  packageName: string;
  label: string;
  kind: 'important' | 'system';
  iconHash: string | null;
  isSystem: boolean;
  installed: boolean;
  protected: boolean;
  rule: { action: RuleAction; dailyLimitMinutes: number | null };
  todaySeconds: number;
  todayBlockedAttempts: number;
}

export interface DailyUsage {
  date: string;
  totals: { screenSeconds: number; wifiBytes: number; mobileBytes: number; blockedAttempts: number };
  apps: { packageName: string; label: string | null; iconHash: string | null; foregroundSeconds: number; wifiBytes: number; mobileBytes: number; blockedAttempts: number }[];
}

export interface WeekUsage {
  days: { date: string; screenSeconds: number; dataBytes: number }[];
}

export interface NotificationItem {
  id: string;
  type: string;
  payload: Record<string, any>;
  read: boolean;
  createdAt: string;
  childName: string | null;
  deviceModel: string | null;
}
