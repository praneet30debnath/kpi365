import type { ReactElement } from 'react';
import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AppProviders } from '../src/main';
import { AppRoutes } from '../src/App';
import { server, http, HttpResponse } from './server';

/** A component inside every provider the app uses, at {@code route}. */
export function renderWithProviders(ui: ReactElement, opts: { route?: string } = {}) {
  return render(
    <AppProviders router={(children) => <MemoryRouter initialEntries={[opts.route ?? '/']}>{children}</MemoryRouter>}>
      {ui}
    </AppProviders>,
  );
}

/** The whole app at {@code route}. */
export function renderApp(route = '/') {
  return renderWithProviders(<AppRoutes />, { route });
}

export const people = {
  member: { id: 'u-emp', name: 'Asha Rao', email: 'asha@acme.com', companyId: 'c1', isAdmin: false, isPlatform: false },
  admin: { id: 'u-hr', name: 'Meera Iyer', email: 'meera@acme.com', companyId: 'c1', isAdmin: true, isPlatform: false },
  owner: { id: 'p1', name: 'Platform Owner', email: 'owner@kpi365.app', companyId: null, isAdmin: false, isPlatform: true },
};

/** The whole app at {@code route}, already signed in as {@code user}. */
export function renderAs(user: (typeof people)[keyof typeof people], route: string) {
  server.use(http.post('/api/auth/refresh', () => HttpResponse.json({ accessToken: 'test-token', user })));
  return renderApp(route);
}
