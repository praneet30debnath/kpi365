import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';

/** Default: nobody is signed in. Tests add their own handlers with server.use(...). */
export const server = setupServer(
  http.post('/api/auth/refresh', () =>
    HttpResponse.json({ code: 'UNAUTHENTICATED', message: 'Please sign in' }, { status: 401 })),
);

export { http, HttpResponse };
