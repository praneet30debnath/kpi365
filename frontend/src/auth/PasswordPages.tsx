import { useState, type FormEvent } from 'react';
import { Alert, Anchor, Button, PasswordInput, Stack, Text, TextInput } from '@mantine/core';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { api } from '../api/client';
import type { SessionView } from '../api/types';
import { homeFor, useAuth } from './AuthContext';
import { AuthLayout } from './AuthLayout';
import { ErrorAlert } from '../components/ErrorAlert';

const MIN_PASSWORD = 8;

/** New password + confirmation, with the rules shown as you type. */
function NewPasswordFields({ value, onChange }: {
  value: { password: string; confirm: string };
  onChange: (v: { password: string; confirm: string }) => void;
}) {
  const mismatch = value.confirm.length > 0 && value.confirm !== value.password;
  return (
    <>
      <PasswordInput label="New password" autoComplete="new-password" required value={value.password}
                     description={`At least ${MIN_PASSWORD} characters`}
                     onChange={(e) => onChange({ ...value, password: e.currentTarget.value })} />
      <PasswordInput label="Confirm password" autoComplete="new-password" required value={value.confirm}
                     error={mismatch ? 'The two passwords are different' : undefined}
                     onChange={(e) => onChange({ ...value, confirm: e.currentTarget.value })} />
    </>
  );
}

function passwordOk(v: { password: string; confirm: string }) {
  return v.password.length >= MIN_PASSWORD && v.password === v.confirm;
}

function IncompleteLink() {
  return (
    <Alert color="marigold" variant="light">
      This link is incomplete. Open the link from your email again, or ask your HR team to send a new one.
    </Alert>
  );
}

export function AcceptInvitePage() {
  const [params] = useSearchParams();
  const token = params.get('token');
  const { adopt } = useAuth();
  const navigate = useNavigate();
  const [pw, setPw] = useState({ password: '', confirm: '' });
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const s = await api<SessionView>('/api/auth/accept-invite', { method: 'POST', body: { token, password: pw.password } });
      adopt(s);
      navigate(homeFor(s.user), { replace: true });
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthLayout title="Welcome to KPI365">
      {!token ? <IncompleteLink /> : (
        <form onSubmit={submit} noValidate>
          <Stack gap="md">
            <Text c="dimmed">Choose a password to finish setting up your account.</Text>
            <ErrorAlert error={error} />
            <NewPasswordFields value={pw} onChange={setPw} />
            <Button type="submit" size="md" loading={busy} disabled={!passwordOk(pw)}>Set password and sign in</Button>
          </Stack>
        </form>
      )}
    </AuthLayout>
  );
}

export function ForgotPasswordPage() {
  const [email, setEmail] = useState('');
  const [sentTo, setSentTo] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await api('/api/auth/forgot-password', { method: 'POST', body: { email: email.trim() } });
      setSentTo(email.trim());
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthLayout title="Reset your password">
      {sentTo ? (
        <Stack gap="md">
          <Text>If {sentTo} has an account, a reset link is on its way. It works for 48 hours.</Text>
          <Anchor component={Link} to="/login">Back to sign in</Anchor>
        </Stack>
      ) : (
        <form onSubmit={submit} noValidate>
          <Stack gap="md">
            <Text c="dimmed">We'll email you a link to choose a new password.</Text>
            <ErrorAlert error={error} />
            <TextInput label="Email" type="email" autoComplete="email" required value={email}
                       onChange={(e) => setEmail(e.currentTarget.value)} />
            <Button type="submit" size="md" loading={busy} disabled={!email.includes('@')}>Send reset link</Button>
            <Anchor component={Link} to="/login" size="sm">Back to sign in</Anchor>
          </Stack>
        </form>
      )}
    </AuthLayout>
  );
}

export function ResetPasswordPage() {
  const [params] = useSearchParams();
  const token = params.get('token');
  const navigate = useNavigate();
  const [pw, setPw] = useState({ password: '', confirm: '' });
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await api('/api/auth/reset-password', { method: 'POST', body: { token, password: pw.password } });
      navigate('/login', { replace: true, state: { notice: 'Password changed. Sign in with your new password.' } });
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthLayout title="Choose a new password">
      {!token ? <IncompleteLink /> : (
        <form onSubmit={submit} noValidate>
          <Stack gap="md">
            <ErrorAlert error={error} />
            <NewPasswordFields value={pw} onChange={setPw} />
            <Button type="submit" size="md" loading={busy} disabled={!passwordOk(pw)}>Change password</Button>
          </Stack>
        </form>
      )}
    </AuthLayout>
  );
}
