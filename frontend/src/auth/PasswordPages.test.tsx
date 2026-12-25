import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../../test/server';
import { renderApp } from '../../test/render';

const member = { id: 'u1', name: 'Asha Rao', email: 'asha@acme.com', companyId: 'c1', isAdmin: false, isPlatform: false };

async function choosePassword(pw: string, confirm = pw) {
  await userEvent.type(await screen.findByLabelText(/^New password/), pw);
  await userEvent.type(screen.getByLabelText(/^Confirm password/), confirm);
}

test('acceptInvite_setsPassword_andSignsIn', async () => {
  let sent: unknown;
  server.use(http.post('/api/auth/accept-invite', async ({ request }) => {
    sent = await request.json();
    return HttpResponse.json({ accessToken: 't', user: member });
  }));
  renderApp('/accept-invite?token=abc123');
  await choosePassword('long-password-1');
  await userEvent.click(screen.getByRole('button', { name: 'Set password and sign in' }));
  expect(await screen.findByRole('heading', { name: 'My reviews' })).toBeInTheDocument();
  expect(sent).toEqual({ token: 'abc123', password: 'long-password-1' });
});

test('acceptInvite_expiredToken_showsMessage', async () => {
  server.use(http.post('/api/auth/accept-invite', () =>
    HttpResponse.json({ code: 'TOKEN_INVALID', message: 'This link has expired or was already used' }, { status: 400 })));
  renderApp('/accept-invite?token=old');
  await choosePassword('long-password-1');
  await userEvent.click(screen.getByRole('button', { name: 'Set password and sign in' }));
  expect(await screen.findByText('This link has expired or was already used')).toBeInTheDocument();
});

test('passwords_mustMatch', async () => {
  renderApp('/accept-invite?token=abc');
  await choosePassword('long-password-1', 'long-password-2');
  expect(screen.getByText('The two passwords are different')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Set password and sign in' })).toBeDisabled();
});

test('password_tooShort_blocksSubmit', async () => {
  renderApp('/accept-invite?token=abc');
  await choosePassword('short');
  expect(screen.getByRole('button', { name: 'Set password and sign in' })).toBeDisabled();
});

test('forgotPassword_alwaysShowsCheckYourEmail', async () => {
  server.use(http.post('/api/auth/forgot-password', () => new HttpResponse(null, { status: 204 })));
  renderApp('/forgot-password');
  await userEvent.type(await screen.findByLabelText(/^Email/), 'who@acme.com');
  await userEvent.click(screen.getByRole('button', { name: 'Send reset link' }));
  expect(await screen.findByText(/If who@acme.com has an account/)).toBeInTheDocument();
});

test('reset_success_goesToLogin', async () => {
  server.use(http.post('/api/auth/reset-password', () => new HttpResponse(null, { status: 204 })));
  renderApp('/reset-password?token=r1');
  await choosePassword('long-password-1');
  await userEvent.click(screen.getByRole('button', { name: 'Change password' }));
  expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  expect(screen.getByText('Password changed. Sign in with your new password.')).toBeInTheDocument();
});

test('reset_missingToken_showsIncompleteLink', async () => {
  renderApp('/reset-password');
  expect(await screen.findByText(/This link is incomplete/)).toBeInTheDocument();
});
