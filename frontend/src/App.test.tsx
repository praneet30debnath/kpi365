import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, renderWithProviders } from '../test/render';
import { ThemeToggle } from './components/ThemeToggle';

test('app_noSession_showsLogin', async () => {
  renderApp('/');
  expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
});

test('themeToggle_switchesScheme', async () => {
  renderWithProviders(<ThemeToggle />);
  await userEvent.click(screen.getByRole('radio', { name: 'Dark' }));
  expect(document.documentElement).toHaveAttribute('data-mantine-color-scheme', 'dark');
  await userEvent.click(screen.getByRole('radio', { name: 'Light' }));
  expect(document.documentElement).toHaveAttribute('data-mantine-color-scheme', 'light');
});
