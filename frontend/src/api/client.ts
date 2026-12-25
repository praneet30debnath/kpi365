import type { SessionView } from './types';

/** An error the API returned as {code, message, details?}. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly details?: unknown[],
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

export interface RequestOptions {
  method?: string;
  /** Sent as JSON. */
  body?: unknown;
  /** Sent as-is (for CSV uploads), with {@link contentType}. */
  raw?: BodyInit;
  contentType?: string;
}

// The access token lives only in memory; a reload gets a new one from the refresh cookie.
let accessToken: string | null = null;
let refreshing: Promise<SessionView | null> | null = null;
let sessionLost: (() => void) | null = null;
let sessionRenewed: ((s: SessionView) => void) | null = null;

export function setAccessToken(token: string | null) {
  accessToken = token;
}

export function onSessionLost(cb: (() => void) | null) {
  sessionLost = cb;
}

export function onSessionRenewed(cb: ((s: SessionView) => void) | null) {
  sessionRenewed = cb;
}

function url(path: string) {
  return new URL(path, window.location.origin).toString();
}

function send(path: string, opts: RequestOptions) {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (accessToken) headers.Authorization = `Bearer ${accessToken}`;
  let body: BodyInit | undefined;
  if (opts.raw !== undefined) {
    body = opts.raw;
    headers['Content-Type'] = opts.contentType ?? 'application/octet-stream';
  } else if (opts.body !== undefined) {
    body = JSON.stringify(opts.body);
    headers['Content-Type'] = 'application/json';
  }
  return fetch(url(path), { method: opts.method ?? 'GET', headers, body, credentials: 'include' });
}

async function toError(res: Response): Promise<ApiError> {
  try {
    const b = await res.json();
    if (b && typeof b.code === 'string') return new ApiError(res.status, b.code, b.message ?? b.code, b.details);
  } catch {
    // not the API's error JSON
  }
  return new ApiError(res.status, `HTTP_${res.status}`, `The server answered ${res.status}. Try again in a moment.`);
}

/**
 * Asks for a new access token with the refresh cookie. Concurrent callers share one request, because the
 * server rotates the refresh token on every use.
 */
export function refreshSession(): Promise<SessionView | null> {
  if (!refreshing) {
    const once = () => fetch(url('/api/auth/refresh'), { method: 'POST', credentials: 'include' })
      .then(async (r) => (r.ok ? ((await r.json()) as SessionView) : null))
      .catch(() => null);
    // Tabs share the cookie and the server rotates it on every use: take turns (Web Locks where available), and if
    // another tab won the race anyway, try once more with the cookie it just received.
    const locked = (): Promise<SessionView | null> =>
      (navigator.locks ? navigator.locks.request('kpi365-refresh', once) : once()) as Promise<SessionView | null>;
    refreshing = locked()
      .then((s) => s ?? new Promise<void>((res) => setTimeout(res, 300)).then(locked))
      .then((s) => {
        accessToken = s?.accessToken ?? null;
        if (s) sessionRenewed?.(s);
        return s;
      })
      .finally(() => {
        refreshing = null;
      });
  }
  return refreshing;
}

async function fetchWithRefresh(path: string, opts: RequestOptions): Promise<Response> {
  let res = await send(path, opts);
  if (res.status === 401 && !path.startsWith('/api/auth/')) {
    const s = await refreshSession();
    if (!s) {
      sessionLost?.();
      throw await toError(res);
    }
    res = await send(path, opts);
    if (res.status === 401) sessionLost?.();
  }
  return res;
}

/** JSON request to the API. 204 resolves to undefined; any other non-2xx rejects with {@link ApiError}. */
export async function api<T = unknown>(path: string, opts: RequestOptions = {}): Promise<T> {
  const res = await fetchWithRefresh(path, opts);
  if (!res.ok) throw await toError(res);
  if (res.status === 204) return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

/** Downloads an authenticated file (CSV exports) and hands it to the browser to save. */
export async function downloadFile(path: string, filename: string): Promise<void> {
  const res = await fetchWithRefresh(path, {});
  if (!res.ok) throw await toError(res);
  const blob = await res.blob();
  const href = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = href;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  URL.revokeObjectURL(href);
}
