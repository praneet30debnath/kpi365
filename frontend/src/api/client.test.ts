import { http, HttpResponse, delay } from 'msw';
import { server } from '../../test/server';
import { api, ApiError, onSessionLost, setAccessToken } from './client';

const user = { id: 'u1', name: 'Asha', email: 'asha@acme.com', companyId: 'c1', isAdmin: false, isPlatform: false };

beforeEach(() => {
  setAccessToken(null);
  onSessionLost(null);
});

test('client_sendsBearerAndParsesJson', async () => {
  setAccessToken('t1');
  server.use(http.get('/api/thing', ({ request }) =>
    HttpResponse.json({ auth: request.headers.get('authorization') })));
  expect(await api<{ auth: string }>('/api/thing')).toEqual({ auth: 'Bearer t1' });
});

test('client_204_isUndefined', async () => {
  server.use(http.post('/api/thing', () => new HttpResponse(null, { status: 204 })));
  expect(await api('/api/thing', { method: 'POST' })).toBeUndefined();
});

test('client_errorBody_becomesApiError', async () => {
  server.use(http.put('/api/thing', () =>
    HttpResponse.json({ code: 'STALE_VERSION', message: 'Someone else changed this', details: [{ fieldId: 'f' }] },
      { status: 409 })));
  const err = (await api('/api/thing', { method: 'PUT', body: { a: 1 } }).catch((e) => e)) as ApiError;
  expect(err).toBeInstanceOf(ApiError);
  expect(err).toMatchObject({ status: 409, code: 'STALE_VERSION', message: 'Someone else changed this' });
  expect(err.details).toEqual([{ fieldId: 'f' }]);
});

test('client_nonJsonError_hasHttpCode', async () => {
  server.use(http.get('/api/thing', () => new HttpResponse('oops', { status: 502 })));
  await expect(api('/api/thing')).rejects.toMatchObject({ status: 502, code: 'HTTP_502' });
});

test('client_401_refreshesOnceAndRetries', async () => {
  setAccessToken('old');
  server.use(
    http.get('/api/thing', ({ request }) => request.headers.get('authorization') === 'Bearer new'
      ? HttpResponse.json({ ok: true })
      : HttpResponse.json({ code: 'UNAUTHENTICATED', message: 'expired' }, { status: 401 })),
    http.post('/api/auth/refresh', () => HttpResponse.json({ accessToken: 'new', user })),
  );
  expect(await api('/api/thing')).toEqual({ ok: true });
});

test('client_concurrent401_singleRefresh', async () => {
  setAccessToken('old');
  let refreshes = 0;
  server.use(
    http.get('/api/thing/:n', ({ request, params }) => request.headers.get('authorization') === 'Bearer new'
      ? HttpResponse.json({ n: params.n })
      : HttpResponse.json({ code: 'UNAUTHENTICATED', message: 'expired' }, { status: 401 })),
    http.post('/api/auth/refresh', async () => {
      refreshes++;
      await delay(50);
      return HttpResponse.json({ accessToken: 'new', user });
    }),
  );
  const results = await Promise.all(['1', '2', '3'].map((n) => api(`/api/thing/${n}`)));
  expect(results).toEqual([{ n: '1' }, { n: '2' }, { n: '3' }]);
  expect(refreshes).toBe(1);
});

test('client_refreshFails_logsOut', async () => {
  setAccessToken('old');
  const lost = vi.fn();
  onSessionLost(lost);
  server.use(http.get('/api/thing', () =>
    HttpResponse.json({ code: 'UNAUTHENTICATED', message: 'expired' }, { status: 401 })));
  await expect(api('/api/thing')).rejects.toMatchObject({ status: 401 });
  expect(lost).toHaveBeenCalledTimes(1);
});

test('client_authEndpoints_neverTriggerRefresh', async () => {
  let refreshes = 0;
  server.use(
    http.post('/api/auth/login', () => HttpResponse.json({ code: 'BAD_CREDENTIALS', message: 'Wrong email or password' },
      { status: 401 })),
    http.post('/api/auth/refresh', () => {
      refreshes++;
      return HttpResponse.json({}, { status: 401 });
    }),
  );
  await expect(api('/api/auth/login', { method: 'POST', body: {} })).rejects.toMatchObject({ status: 401 });
  expect(refreshes).toBe(0);
});
