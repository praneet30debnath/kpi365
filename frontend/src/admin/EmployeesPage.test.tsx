import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../../test/server';
import { renderAs, people } from '../../test/render';

const base = { isAdmin: false, roleTitle: 'Sales', department: 'West', status: 'ACTIVE', directReportCount: 0, version: 3 };
const ravi = { ...base, id: 'u-ravi', name: 'Ravi Kumar', email: 'ravi@acme.com', managerId: null, managerName: null, directReportCount: 1 };
const asha = { ...base, id: 'u-asha', name: 'Asha Rao', email: 'asha@acme.com', managerId: 'u-ravi', managerName: 'Ravi Kumar' };

function usersApi() {
  const users = [ravi, asha].map((u) => ({ ...u }));
  const calls: unknown[] = [];
  server.use(
    http.get('/api/users', () => HttpResponse.json(users)),
    http.post('/api/users', async ({ request }) => {
      const b = (await request.json()) as Record<string, unknown>;
      calls.push(['create', b]);
      const u = { ...base, id: 'u-new', managerName: null, ...b } as typeof ravi;
      users.push(u);
      return HttpResponse.json(u, { status: 201 });
    }),
    http.patch('/api/users/:id', async ({ request, params }) => {
      const b = (await request.json()) as Record<string, unknown>;
      calls.push(['patch', params.id, b]);
      return HttpResponse.json({ ...users.find((u) => u.id === params.id), ...b });
    }),
    http.post('/api/users/:id/deactivate', ({ params }) => {
      calls.push(['deactivate', params.id]);
      return new HttpResponse(null, { status: 204 });
    }),
  );
  return calls;
}

test('employees_listed', async () => {
  usersApi();
  renderAs(people.admin, '/admin/employees');
  const row = (await screen.findByRole('cell', { name: /Asha Rao/ })).closest('tr')!;
  expect(within(row).getByText('Ravi Kumar')).toBeInTheDocument();
  expect(within(row).getByText('Active')).toBeInTheDocument();
});

test('addEmployee_postsAndRefreshes', async () => {
  const calls = usersApi();
  renderAs(people.admin, '/admin/employees');
  await userEvent.click(await screen.findByRole('button', { name: 'Add employee' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.type(within(dialog).getByLabelText(/^Name/), 'Kiran Shah');
  await userEvent.type(within(dialog).getByLabelText(/^Email/), 'kiran@acme.com');
  await userEvent.type(within(dialog).getByLabelText(/^Role/), 'Sales');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Add and send invite' }));
  expect(await screen.findByRole('cell', { name: /Kiran Shah/ })).toBeInTheDocument();
  expect(calls[0]).toEqual(['create', { name: 'Kiran Shah', email: 'kiran@acme.com', roleTitle: 'Sales',
    department: null, managerId: null, isAdmin: false }]);
});

test('editManager_sendsVersion', async () => {
  const calls = usersApi();
  renderAs(people.admin, '/admin/employees');
  await userEvent.click(await screen.findByRole('button', { name: 'Edit Ravi Kumar' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.clear(within(dialog).getByLabelText(/^Department/));
  await userEvent.type(within(dialog).getByLabelText(/^Department/), 'North');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Save changes' }));
  await screen.findByText('Saved');
  expect(calls[0]).toEqual(['patch', 'u-ravi', expect.objectContaining({ version: 3, department: 'North' })]);
});

test('editStale_showsReloadNotice', async () => {
  usersApi();
  server.use(http.patch('/api/users/:id', () =>
    HttpResponse.json({ code: 'STALE_VERSION', message: 'Someone else changed this record' }, { status: 409 })));
  renderAs(people.admin, '/admin/employees');
  await userEvent.click(await screen.findByRole('button', { name: 'Edit Asha Rao' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Save changes' }));
  expect(await screen.findByText('Someone else changed this')).toBeInTheDocument();
});

test('deactivate_asksFirst', async () => {
  const calls = usersApi();
  renderAs(people.admin, '/admin/employees');
  await userEvent.click(await screen.findByRole('button', { name: 'Edit Asha Rao' }));
  const drawer = await screen.findByRole('dialog');
  await userEvent.click(within(drawer).getByRole('button', { name: 'Deactivate' }));
  expect(calls).toEqual([]);
  const confirm = await screen.findByRole('dialog', { name: 'Deactivate Asha Rao?' });
  await userEvent.click(within(confirm).getByRole('button', { name: 'Deactivate' }));
  await screen.findByText('Asha Rao was deactivated');
  expect(calls).toEqual([['deactivate', 'u-asha']]);
});

test('importCsv_success_showsCount', async () => {
  usersApi();
  server.use(http.post('/api/users/import', () => HttpResponse.json({ created: 12 })));
  renderAs(people.admin, '/admin/employees');
  await userEvent.click(await screen.findByRole('button', { name: 'Import CSV' }));
  const file = new File(['name,email\nA,a@acme.com\n'], 'people.csv', { type: 'text/csv' });
  await userEvent.upload(await screen.findByLabelText(/^CSV file/), file);
  await userEvent.click(screen.getByRole('button', { name: 'Upload' }));
  expect(await screen.findByText('12 people added')).toBeInTheDocument();
});

test('importCsv_rowErrors_listed', async () => {
  usersApi();
  server.use(http.post('/api/users/import', () => HttpResponse.json({
    code: 'CSV_INVALID', message: 'The file has 2 problem(s); nothing was imported',
    details: [{ row: 3, column: 'email', message: 'duplicate email in this file' },
      { row: 5, column: 'manager_email', message: 'no such manager' }],
  }, { status: 422 })));
  renderAs(people.admin, '/admin/employees');
  await userEvent.click(await screen.findByRole('button', { name: 'Import CSV' }));
  await userEvent.upload(await screen.findByLabelText(/^CSV file/), new File(['x'], 'p.csv', { type: 'text/csv' }));
  await userEvent.click(screen.getByRole('button', { name: 'Upload' }));
  expect(await screen.findByText('The file has 2 problem(s); nothing was imported')).toBeInTheDocument();
  expect(screen.getByText('Row 3: duplicate email in this file')).toBeInTheDocument();
  expect(screen.getByText('Row 5: no such manager')).toBeInTheDocument();
  expect(screen.queryByText(/people added/)).not.toBeInTheDocument();
});
