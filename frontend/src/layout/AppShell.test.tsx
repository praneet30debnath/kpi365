import { screen, within } from '@testing-library/react';
import { renderAs, people } from '../../test/render';

function navLinks() {
  return within(screen.getByRole('navigation', { name: 'Main' })).getAllByRole('link').map((a) => a.textContent);
}

test('nav_employee_seesOnlyMemberLinks', async () => {
  renderAs(people.member, '/reviews/mine');
  await screen.findByRole('heading', { name: 'My reviews' });
  expect(navLinks()).toEqual(['My reviews', 'My team', 'Approvals']);
  expect(screen.getByText('Asha Rao')).toBeInTheDocument();
});

test('nav_admin_seesAdminLinks', async () => {
  renderAs(people.admin, '/reviews/mine');
  await screen.findByRole('heading', { name: 'My reviews' });
  expect(navLinks()).toEqual(['My reviews', 'My team', 'Approvals', 'Employees', 'KPI templates', 'Review cycles',
    'Disputes', 'Settings']);
});

test('nav_platform_seesOnlyPlatform', async () => {
  renderAs(people.owner, '/platform');
  await screen.findByRole('heading', { name: 'Companies' });
  expect(navLinks()).toEqual(['Companies']);
});

test('requireRole_nonAdmin_redirectedFromAdminPage', async () => {
  renderAs(people.member, '/admin/employees');
  expect(await screen.findByRole('heading', { name: 'My reviews' })).toBeInTheDocument();
});

test('requireRole_platformOwner_keptOutOfCompanyPages', async () => {
  renderAs(people.owner, '/reviews/mine');
  expect(await screen.findByRole('heading', { name: 'Companies' })).toBeInTheDocument();
});

test('signedOut_deepLink_goesToLogin', async () => {
  const { renderApp } = await import('../../test/render');
  renderApp('/team');
  expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
});
