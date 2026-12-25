import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../../test/server';
import { renderAs, people } from '../../test/render';
import { bossUser, employeeUser } from '../../test/reviewFixture';

const summary = (id: string, name: string, over: Record<string, unknown> = {}) => ({
  id, cycleId: 'cy1', cycleName: 'Q1 2027', employee: { id: `u-${id}`, name }, rater: { id: 'u-mgr', name: 'Ravi Kumar' },
  templateId: 't1', state: 'DRAFT', round: 1, rowVersion: 0, ...over,
});

test('myReviews_hiddenScoreNotShown', async () => {
  server.use(http.get('/api/reviews/mine', () => HttpResponse.json([
    summary('r2', 'Asha Rao', { cycleId: 'cy2', cycleName: 'Q2 2027', state: 'IN_APPROVAL' }),
    summary('r1', 'Asha Rao', { state: 'FINAL', finalScore: 4.2 }),
  ])));
  renderAs(employeeUser, '/reviews/mine');
  const q2 = (await screen.findByText('Q2 2027')).closest('a')!;
  expect(within(q2).getByText('Hidden until approved')).toBeInTheDocument();
  expect(within(q2).queryByRole('img')).not.toBeInTheDocument();
  const q1 = screen.getByText('Q1 2027').closest('a')!;
  expect(within(q1).getByRole('img', { name: 'Score 4.2 out of 5' })).toBeInTheDocument();
  expect(q1).toHaveAttribute('href', '/reviews/r1');
});

test('myReviews_rated_asksForResponse', async () => {
  server.use(http.get('/api/reviews/mine', () => HttpResponse.json([summary('r1', 'Asha Rao', { state: 'RATED', finalScore: 3.6 })])));
  renderAs(employeeUser, '/reviews/mine');
  expect(await screen.findByText('Accept or challenge')).toBeInTheDocument();
});

test('team_listsSubtree_andExports', async () => {
  let exported = '';
  server.use(
    http.get('/api/reviews/mine', () => HttpResponse.json([])),
    http.get('/api/team', () => HttpResponse.json([
      summary('r1', 'Asha Rao', { state: 'FINAL', finalScore: 4 }),
      summary('r2', 'Dev Patel', { rater: { id: 'u-other', name: 'Kiran' } }),
    ])),
    http.get('/api/team/export.csv', ({ request }) => {
      exported = request.url;
      return new HttpResponse('employee_name\n', { headers: { 'Content-Type': 'text/csv' } });
    }),
  );
  renderAs(bossUser, '/team');
  expect(await screen.findByRole('link', { name: 'Asha Rao' })).toHaveAttribute('href', '/reviews/r1');
  expect(screen.getByRole('link', { name: 'Dev Patel' })).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Export CSV' }));
  await vi.waitFor(() => expect(exported).toContain('/api/team/export.csv'));
});

test('team_empty_explains', async () => {
  server.use(http.get('/api/reviews/mine', () => HttpResponse.json([])), http.get('/api/team', () => HttpResponse.json([])));
  renderAs(employeeUser, '/team');
  expect(await screen.findByText(/Nobody reports to you/)).toBeInTheDocument();
});

test('approvals_linksToReview', async () => {
  server.use(http.get('/api/approvals', () => HttpResponse.json([summary('r9', 'Asha Rao', { state: 'IN_APPROVAL', finalScore: 4.4 })])));
  renderAs(bossUser, '/approvals');
  expect(await screen.findByRole('link', { name: /Asha Rao/ })).toHaveAttribute('href', '/reviews/r9');
});

test('approvals_empty_explains', async () => {
  server.use(http.get('/api/approvals', () => HttpResponse.json([])));
  renderAs(bossUser, '/approvals');
  expect(await screen.findByText('Nothing waiting for your approval.')).toBeInTheDocument();
});

test('disputes_blockedBadge', async () => {
  server.use(http.get('/api/disputes', () => HttpResponse.json([
    { reviewId: 'r1', cycleId: 'cy1', employee: { id: 'u1', name: 'Asha Rao' }, rater: { id: 'u2', name: 'Ravi Kumar' },
      reason: 'Revenue was higher', createdAt: '2027-03-30T10:00:00Z', skipLevel: { id: 'u3', name: 'Sunita' },
      skipLevelComment: 'Agree with Asha', blocked: true, rowVersion: 7 },
  ])));
  renderAs(people.admin, '/admin/disputes');
  expect(await screen.findByText('Revenue was higher')).toBeInTheDocument();
  expect(screen.getByText('No Admin can decide this')).toBeInTheDocument();
  expect(screen.getByText(/Agree with Asha/)).toBeInTheDocument();
  expect(screen.getByRole('link', { name: /Asha Rao/ })).toHaveAttribute('href', '/reviews/r1');
});
