import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../../test/server';
import { renderApp } from '../../test/render';

const member = { id: 'u1', name: 'Asha Rao', email: 'asha@acme.com', companyId: 'c1', isAdmin: false, isPlatform: false };
const owner = { id: 'p1', name: 'Owner', email: 'owner@kpi365.app', companyId: null, isAdmin: false, isPlatform: true };

async function signIn(email: string, password: string) {
  await userEvent.type(await screen.findByLabelText(/^Email/), email);
  await userEvent.type(screen.getByLabelText(/^Password/), password);
  await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
}

test('login_success_redirectsToMyReviews', async () => {
  let sent: unknown;
  server.use(http.post('/api/auth/login', async ({ request }) => {
    sent = await request.json();
    return HttpResponse.json({ accessToken: 't', user: member });
  }));
  renderApp('/login');
  await signIn('asha@acme.com', 'password-123');
  expect(await screen.findByRole('heading', { name: 'My reviews' })).toBeInTheDocument();
  expect(sent).toEqual({ email: 'asha@acme.com', password: 'password-123' });
});

test('login_badPassword_showsMessage', async () => {
  server.use(http.post('/api/auth/login', () =>
    HttpResponse.json({ code: 'BAD_CREDENTIALS', message: 'Wrong email or password' }, { status: 401 })));
  renderApp('/login');
  await signIn('asha@acme.com', 'nope-nope');
  expect(await screen.findByText('Wrong email or password')).toBeInTheDocument();
  expect(screen.getByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
});

test('login_platformOwner_goesToPlatform', async () => {
  server.use(http.post('/api/auth/login', () => HttpResponse.json({ accessToken: 't', user: owner })));
  renderApp('/login');
  await signIn('owner@kpi365.app', 'password-123');
  expect(await screen.findByRole('heading', { name: 'Companies' })).toBeInTheDocument();
});

test('login_existingSession_skipsLogin', async () => {
  server.use(http.post('/api/auth/refresh', () => HttpResponse.json({ accessToken: 't', user: member })));
  renderApp('/login');
  expect(await screen.findByRole('heading', { name: 'My reviews' })).toBeInTheDocument();
});
