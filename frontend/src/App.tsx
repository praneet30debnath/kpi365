import { Center, Loader } from '@mantine/core';
import { Navigate, Outlet, Route, Routes, useLocation } from 'react-router-dom';
import { homeFor, useAuth } from './auth/AuthContext';
import { LoginPage } from './auth/LoginPage';
import { AcceptInvitePage, ForgotPasswordPage, ResetPasswordPage } from './auth/PasswordPages';
import { AppShell } from './layout/AppShell';
import { CompaniesPage } from './platform/CompaniesPage';
import { EmployeesPage } from './admin/EmployeesPage';
import { TemplatesPage } from './admin/TemplatesPage';
import { TemplateEditPage } from './admin/TemplateEditPage';
import { CyclesPage } from './admin/CyclesPage';
import { CyclePage } from './admin/CyclePage';
import { SettingsPage } from './admin/SettingsPage';
import { ReviewPage } from './reviews/ReviewPage';
import { MyReviewsPage } from './reviews/MyReviewsPage';
import { TeamPage } from './reviews/TeamPage';
import { ApprovalsPage } from './reviews/ApprovalsPage';
import { DisputesPage } from './admin/DisputesPage';
import { ReportPage } from './admin/ReportPage';

type Role = 'platform' | 'admin' | 'member';

/** Sends people who are not signed in to /login, and people without the role to their own home. */
function RequireRole({ role }: { role: Role }) {
  const { user } = useAuth();
  const location = useLocation();
  if (!user) return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
  const allowed = role === 'platform' ? user.isPlatform : role === 'admin' ? user.isAdmin : !user.isPlatform;
  if (!allowed) return <Navigate to={homeFor(user)} replace />;
  return <Outlet />;
}

function Home() {
  const { user } = useAuth();
  return <Navigate to={user ? homeFor(user) : '/login'} replace />;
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
      <Route element={<AppShell />}>
        <Route element={<RequireRole role="platform" />}>
          <Route path="/platform" element={<CompaniesPage />} />
        </Route>
        <Route element={<RequireRole role="member" />}>
          <Route path="/reviews/mine" element={<MyReviewsPage />} />
          <Route path="/team" element={<TeamPage />} />
          <Route path="/approvals" element={<ApprovalsPage />} />
          <Route path="/reviews/:id" element={<ReviewPage />} />
        </Route>
        <Route element={<RequireRole role="admin" />}>
          <Route path="/admin/employees" element={<EmployeesPage />} />
          <Route path="/admin/templates" element={<TemplatesPage />} />
          <Route path="/admin/templates/:id" element={<TemplateEditPage />} />
          <Route path="/admin/cycles" element={<CyclesPage />} />
          <Route path="/admin/cycles/:id" element={<CyclePage />} />
          <Route path="/admin/cycles/:id/report" element={<ReportPage />} />
          <Route path="/admin/disputes" element={<DisputesPage />} />
          <Route path="/admin/settings" element={<SettingsPage />} />
        </Route>
      </Route>
      <Route path="*" element={<Home />} />
    </Routes>
  );
}
