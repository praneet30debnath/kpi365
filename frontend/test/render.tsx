import type { ReactElement } from 'react';
import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AppProviders } from '../src/main';
import { AppRoutes } from '../src/App';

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
