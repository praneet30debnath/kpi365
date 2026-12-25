import { useState, type FormEvent } from 'react';
import { Alert, Anchor, Button, PasswordInput, Stack, TextInput } from '@mantine/core';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { homeFor, useAuth } from './AuthContext';
import { AuthLayout } from './AuthLayout';
import { ErrorAlert } from '../components/ErrorAlert';

export function LoginPage() {
  const { user, login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const notice = (location.state as { notice?: string } | null)?.notice;

  if (user) return <Navigate to={(location.state as { from?: string } | null)?.from ?? homeFor(user)} replace />;

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const u = await login(email.trim(), password);
      navigate((location.state as { from?: string } | null)?.from ?? homeFor(u), { replace: true });
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthLayout title="Sign in">
      <form onSubmit={submit} noValidate>
        <Stack gap="md">
          {notice && !error && <Alert color="teal" variant="light">{notice}</Alert>}
          <ErrorAlert error={error} />
          <TextInput label="Email" type="email" autoComplete="email" required value={email}
                     onChange={(e) => setEmail(e.currentTarget.value)} />
          <PasswordInput label="Password" autoComplete="current-password" required value={password}
                         onChange={(e) => setPassword(e.currentTarget.value)} />
          <Button type="submit" loading={busy} disabled={!email || !password} size="md">Sign in</Button>
          <Anchor component={Link} to="/forgot-password" size="sm">Forgot your password?</Anchor>
        </Stack>
      </form>
    </AuthLayout>
  );
}
