import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../../test/server';
import { renderAs, people } from '../../test/render';

const day = (offset: number) => new Date(Date.now() + offset * 86400000).toISOString().slice(0, 10);

function cycle(over: Record<string, unknown> = {}) {
  return { id: 'cy1', name: 'Q1 2027', startDate: day(-10), endDate: day(80), targetLockDate: day(5), ratingDeadline: day(60),
    status: 'OPEN', approvalLevels: 2, challengeWindowDays: 7, openedAt: '2027-01-01T00:00:00Z', closedAt: null, rowVersion: 2, ...over };
}

const review = (id: string, name: string, over: Record<string, unknown> = {}) => ({
  id, cycleId: 'cy1', cycleName: 'Q1 2027', employee: { id: `u-${id}`, name }, rater: { id: 'u-ravi', name: 'Ravi Kumar' },
  templateId: 't1', state: 'DRAFT', round: 1, rowVersion: 0, ...over,
});

function cycleApi(c: ReturnType<typeof cycle>, reviews = [review('r1', 'Asha Rao')]) {
  const calls: string[] = [];
  server.use(
    http.get('/api/cycles/cy1', () => HttpResponse.json(c)),
    http.get('/api/cycles/cy1/overview', () => HttpResponse.json({ counts: { DRAFT: reviews.length }, needsRater: 1, needsTemplate: 0, overdue: 0 })),
    http.get('/api/cycles/cy1/reviews', ({ request }) => {
      calls.push(`list ${new URL(request.url).search}`);
      return HttpResponse.json(reviews);
    }),
    http.get('/api/users', () => HttpResponse.json([
      { id: 'u-ravi', name: 'Ravi Kumar', email: 'ravi@acme.com', status: 'ACTIVE', isAdmin: false, managerId: null, managerName: null, roleTitle: null, department: null, directReportCount: 2, version: 0 },
      { id: 'u-meera', name: 'Meera Iyer', email: 'meera@acme.com', status: 'ACTIVE', isAdmin: true, managerId: null, managerName: null, roleTitle: null, department: null, directReportCount: 0, version: 0 },
    ])),
    http.get('/api/templates', () => HttpResponse.json([])),
  );
  return calls;
}

test('createCycle_badDates_showsServerMessage', async () => {
  server.use(
    http.get('/api/cycles', () => HttpResponse.json([])),
    http.post('/api/cycles', () => HttpResponse.json({ code: 'INVALID_DATES', message: "The cycle dates don't fit together",
      details: ['Targets must lock within the review period'] }, { status: 400 })),
  );
  renderAs(people.admin, '/admin/cycles');
  await userEvent.click(await screen.findByRole('button', { name: 'New cycle' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.type(within(dialog).getByLabelText(/^Name/), 'Q1 2027');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Create cycle' }));
  expect(await within(dialog).findByText("The cycle dates don't fit together")).toBeInTheDocument();
  expect(within(dialog).getByText('Targets must lock within the review period')).toBeInTheDocument();
});

test('openCycle_showsReviews', async () => {
  let c = cycle({ status: 'DRAFT', approvalLevels: null });
  cycleApi(c);
  server.use(
    http.get('/api/cycles/cy1', () => HttpResponse.json(c)),
    http.post('/api/cycles/cy1/open', async ({ request }) => {
      expect(await request.json()).toEqual({ rowVersion: 2 });
      c = cycle({ rowVersion: 3 });
      return HttpResponse.json(c);
    }),
  );
  renderAs(people.admin, '/admin/cycles/cy1');
  await userEvent.click(await screen.findByRole('button', { name: 'Open cycle' }));
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Open cycle' }));
  expect(await screen.findByRole('link', { name: 'Asha Rao' })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Close cycle' })).toBeInTheDocument();
});

test('closeCycle_notFinal_explains', async () => {
  cycleApi(cycle());
  server.use(http.post('/api/cycles/cy1/close', () => HttpResponse.json({ code: 'REVIEWS_NOT_FINAL',
    message: 'Every review must be final before the cycle can close',
    details: [{ reviewId: 'r1' }, { reviewId: 'r2' }, { reviewId: 'r3' }] }, { status: 409 })));
  renderAs(people.admin, '/admin/cycles/cy1');
  await userEvent.click(await screen.findByRole('button', { name: 'Close cycle' }));
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Close cycle' }));
  expect(await screen.findByText('3 reviews are not final yet. Close the cycle once every review is final or excluded.')).toBeInTheDocument();
});

test('needsRaterFilter_andAssignRater', async () => {
  const calls = cycleApi(cycle(), [review('r1', 'Asha Rao', { rater: undefined })]);
  let sent: unknown;
  server.use(http.put('/api/reviews/r1/rater', async ({ request }) => {
    sent = await request.json();
    return HttpResponse.json({});
  }));
  renderAs(people.admin, '/admin/cycles/cy1');
  await userEvent.click(await screen.findByRole('checkbox', { name: /1 need a rater/ }));
  await screen.findByRole('link', { name: 'Asha Rao' });
  expect(calls).toContain('list ?needsRater=true');
  await userEvent.click(screen.getByRole('button', { name: 'Assign rater for Asha Rao' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.click(within(dialog).getByRole('textbox', { name: /^Rater/ }));
  await userEvent.click(await screen.findByRole('option', { name: 'Ravi Kumar' }));
  await userEvent.click(within(dialog).getByRole('button', { name: 'Assign rater' }));
  await screen.findByText('Rater assigned');
  expect(sent).toEqual({ rowVersion: 0, raterId: 'u-ravi' });
});

test('targetImport_afterLock_asksForReason', async () => {
  cycleApi(cycle({ targetLockDate: day(-1) }));
  let url = '';
  server.use(http.post('/api/cycles/cy1/targets/import', ({ request }) => {
    url = request.url;
    return HttpResponse.json({ updated: 4 });
  }));
  renderAs(people.admin, '/admin/cycles/cy1');
  await userEvent.click(await screen.findByRole('button', { name: 'Upload targets' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.upload(within(dialog).getByLabelText(/^CSV file/), new File(['x'], 't.csv', { type: 'text/csv' }));
  expect(within(dialog).getByRole('button', { name: 'Upload' })).toBeDisabled();
  await userEvent.type(within(dialog).getByLabelText(/^Reason for changing locked targets/), 'New territory');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Upload' }));
  expect(await within(dialog).findByText('4 targets updated')).toBeInTheDocument();
  expect(new URL(url).searchParams.get('reason')).toBe('New territory');
});

test('settings_saveLevels', async () => {
  let sent: unknown;
  server.use(
    http.get('/api/company/settings', () => HttpResponse.json({ approvalLevels: 2, challengeWindowDays: 7 })),
    http.patch('/api/company/settings', async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json({ approvalLevels: 1, challengeWindowDays: 7 });
    }),
  );
  renderAs(people.admin, '/admin/settings');
  await userEvent.click(await screen.findByRole('radio', { name: '1 level' }));
  await userEvent.click(screen.getByRole('button', { name: 'Save settings' }));
  expect(await screen.findByText('Settings saved')).toBeInTheDocument();
  expect(sent).toEqual({ approvalLevels: 1, challengeWindowDays: 7 });
});
