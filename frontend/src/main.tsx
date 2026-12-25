import '@fontsource/instrument-sans/400.css';
import '@fontsource/instrument-sans/500.css';
import '@fontsource/instrument-sans/600.css';
import '@fontsource/bricolage-grotesque/600.css';
import '@fontsource/bricolage-grotesque/700.css';
import '@mantine/core/styles.css';
import '@mantine/notifications/styles.css';
import './styles.css';

import { StrictMode, useState, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { MantineProvider, localStorageColorSchemeManager } from '@mantine/core';
import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { theme, resolver } from './theme';
import { AuthProvider } from './auth/AuthContext';
import { AppRoutes } from './App';

const colorSchemeManager = localStorageColorSchemeManager({ key: 'kpi365-color-scheme' });

/** Every provider the app needs; tests pass a MemoryRouter instead of the browser router. */
export function AppProviders({ children, router }: { children: ReactNode; router: (c: ReactNode) => ReactNode }) {
  const [queryClient] = useState(
    () => new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 10_000, refetchOnWindowFocus: false } } }),
  );
  return (
    <MantineProvider theme={theme} cssVariablesResolver={resolver} defaultColorScheme="auto"
                     colorSchemeManager={colorSchemeManager}>
      <Notifications position="top-right" />
      <QueryClientProvider client={queryClient}>
        {router(<AuthProvider>{children}</AuthProvider>)}
      </QueryClientProvider>
    </MantineProvider>
  );
}

const root = document.getElementById('root');
if (root) {
  createRoot(root).render(
    <StrictMode>
      <AppProviders router={(c) => <BrowserRouter>{c}</BrowserRouter>}>
        <AppRoutes />
      </AppProviders>
    </StrictMode>,
  );
}
