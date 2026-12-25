import { Center, Loader, Title } from '@mantine/core';
import { Navigate, Route, Routes, useLocation } from 'react-router-dom';
import type { ReactNode } from 'react';
import { homeFor, useAuth } from './auth/AuthContext';
import { LoginPage } from './auth/LoginPage';
import { AcceptInvitePage, ForgotPasswordPage, ResetPasswordPage } from './auth/PasswordPages';

function RequireSignIn({ children }: { children: ReactNode }) {
  const { user } = useAuth();
  const location = useLocation();
  if (!user) return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
  return <>{children}</>;
}

function Home() {
  const { user } = useAuth();
  return user ? <Navigate to={homeFor(user)} replace /> : <Navigate to="/login" replace />;
}

export function AppRoutes() {
  const { booting } = useAuth();
  if (booting) {
    return (
      <Center h="100vh">
        <Loader aria-label="Loading" />
      </Center>
    );
  }
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/accept-invite" element={<AcceptInvitePage />} />
      <Route path="/forgot-password" element={<ForgotPasswordPage />} />
      <Route path="/reset-password" element={<ResetPasswordPage />} />
      <Route path="/reviews/mine" element={<RequireSignIn><Title order={1}>My reviews</Title></RequireSignIn>} />
      <Route path="/platform" element={<RequireSignIn><Title order={1}>Companies</Title></RequireSignIn>} />
      <Route path="*" element={<Home />} />
    </Routes>
  );
}
