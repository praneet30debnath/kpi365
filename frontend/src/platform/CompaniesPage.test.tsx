import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../../test/server';
import { renderAs, people } from '../../test/render';

type Company = { id: string; name: string; status: string; userCount: number; createdAt: string };

function companiesApi(initial: Company[]) {
  const companies = [...initial];
  const calls: string[] = [];
  server.use(
    http.get('/api/platform/companies', () => HttpResponse.json(companies)),
    http.post('/api/platform/companies', async ({ request }) => {
      const b = (await request.json()) as { name: string; adminName: string; adminEmail: string };
      const c = { id: 'c-new', name: b.name, status: 'ACTIVE', userCount: 1, createdAt: '2026-12-25T10:00:00Z' };
      companies.push(c);
      calls.push(`create ${b.name} ${b.adminName} ${b.adminEmail}`);
      return HttpResponse.json({ ...c, admin: { id: 'a1', email: b.adminEmail, status: 'INVITED' } }, { status: 201 });
    }),
    http.post('/api/platform/companies/:id/suspend', ({ params }) => {
      calls.push(`suspend ${params.id}`);
      companies.forEach((c) => { if (c.id === params.id) c.status = 'SUSPENDED'; });
      return new HttpResponse(null, { status: 204 });
    }),
  );
  return calls;
}

test('companies_createShowsInTable', async () => {
  const calls = companiesApi([{ id: 'c1', name: 'Acme', status: 'ACTIVE', userCount: 12, createdAt: '2026-12-01T10:00:00Z' }]);
  renderAs(people.owner, '/platform');
  expect(await screen.findByRole('cell', { name: 'Acme' })).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'New company' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.type(within(dialog).getByLabelText(/^Company name/), 'Globex');
  await userEvent.type(within(dialog).getByLabelText(/^First Admin's name/), 'Hank Scorpio');
  await userEvent.type(within(dialog).getByLabelText(/^First Admin's email/), 'hank@globex.com');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Create company' }));
  expect(await screen.findByRole('cell', { name: 'Globex' })).toBeInTheDocument();
  expect(calls).toContain('create Globex Hank Scorpio hank@globex.com');
  expect(await screen.findByText(/Invite ready for hank@globex.com/)).toBeInTheDocument();
});

test('companies_suspendAsksFirst', async () => {
  const calls = companiesApi([{ id: 'c1', name: 'Acme', status: 'ACTIVE', userCount: 12, createdAt: '2026-12-01T10:00:00Z' }]);
  renderAs(people.owner, '/platform');
  await userEvent.click(await screen.findByRole('button', { name: 'Suspend Acme' }));
  expect(calls).toEqual([]);
  const dialog = await screen.findByRole('dialog');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Suspend' }));
  expect(await screen.findByText('Suspended')).toBeInTheDocument();
  expect(calls).toEqual(['suspend c1']);
});

// On a phone the table is wider than the screen: it must scroll inside its panel, not spill past the rounded edge
test('companies_tableScrollsInsideItsPanel', async () => {
  companiesApi([{ id: 'c1', name: 'Acme', status: 'ACTIVE', userCount: 12, createdAt: '2026-12-01T10:00:00Z' }]);
  renderAs(people.owner, '/platform');
  const table = (await screen.findByRole('cell', { name: 'Acme' })).closest('table')!;
  expect(table.closest('[data-table-panel]')).toHaveStyle({ overflowX: 'auto' });
});

// On a phone each company is a card with its actions visible, not a squeezed table
test('companies_phone_showsCards', async () => {
  const matchMedia = window.matchMedia;
  window.matchMedia = ((q: string) => ({ ...matchMedia(q), matches: q.includes('max-width') })) as typeof window.matchMedia;
  try {
    companiesApi([{ id: 'c1', name: 'Samadhaan', status: 'ACTIVE', userCount: 1, createdAt: '2026-12-25T10:00:00Z' }]);
    renderAs(people.owner, '/platform');
    const card = (await screen.findByText('Samadhaan')).closest('[data-company-card]')!;
    expect(card).toBeInTheDocument();
    expect(within(card as HTMLElement).getByText('Active')).toBeInTheDocument();
    expect(within(card as HTMLElement).getByRole('button', { name: 'Suspend Samadhaan' })).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  } finally {
    window.matchMedia = matchMedia;
  }
});
