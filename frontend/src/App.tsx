import { Center, Loader } from '@mantine/core';
import { Navigate, Route, Routes } from 'react-router-dom';
import { useAuth } from './auth/AuthContext';
import { LoginPage } from './auth/LoginPage';

export function AppRoutes() {
  const { user, booting } = useAuth();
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
      <Route path="*" element={user ? <div /> : <Navigate to="/login" replace />} />
    </Routes>
  );
}
