import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../../test/server';
import { renderAs } from '../../test/render';
import { adminUser, employeeUser, raterUser, reviewView } from '../../test/reviewFixture';

function serve(view: ReturnType<typeof reviewView>) {
  let gets = 0;
  server.use(http.get('/api/reviews/r1', () => {
    gets++;
    return HttpResponse.json(view);
  }));
  return () => gets;
}

test('reviewPage_employeeBeforeRated_noMarks', async () => {
  serve(reviewView({ state: 'IN_APPROVAL', viewerRoles: ['EMPLOYEE'] }));
  renderAs(employeeUser, '/reviews/r1');
  expect(await screen.findByText(/Your rating is being prepared/)).toBeInTheDocument();
  expect(screen.getByText('₹10,00,000')).toBeInTheDocument(); // target is always shown
  expect(screen.queryByRole('img', { name: /^Score/ })).not.toBeInTheDocument();
  expect(screen.getAllByText('Hidden until approved').length).toBeGreaterThan(0);
  expect(screen.getAllByText('In approval').map((e) => e.closest('li')).find(Boolean)).toHaveAttribute('aria-current', 'step');
  expect(screen.queryByRole('button', { name: /Save marks/ })).not.toBeInTheDocument();
});

test('reviewPage_employeeRated_seesScores', async () => {
  serve(reviewView({ state: 'RATED', viewerRoles: ['EMPLOYEE'], finalScore: 3.6,
    challengeDeadline: '2027-04-04T10:00:00Z', ratedAt: '2027-03-28T10:00:00Z',
    items: [
      { fieldId: 'f1', name: 'Teamwork', type: 'RATING_1_5', weight: 60, rating: 4, score: 4, comment: 'Helped the new joiners' },
      { fieldId: 'f2', name: 'Revenue', type: 'NUMERIC', unit: 'INR', weight: 40, target: 1000000, actual: 850000, score: 3 },
    ] }));
  renderAs(employeeUser, '/reviews/r1');
  expect(await screen.findByRole('img', { name: 'Score 3.6 out of 5' })).toBeInTheDocument();
  expect(screen.getByRole('img', { name: 'Score 3 out of 5' })).toBeInTheDocument();
  expect(screen.getByText('Helped the new joiners')).toBeInTheDocument();
  expect(screen.getByText('₹8,50,000')).toBeInTheDocument();
});

test('rater_savesMarks_showsServerScore', async () => {
  let view = reviewView();
  let sent: unknown;
  server.use(
    http.get('/api/reviews/r1', () => HttpResponse.json(view)),
    http.put('/api/reviews/r1/marks', async ({ request }) => {
      sent = await request.json();
      view = reviewView({ rowVersion: 4, items: [
        { fieldId: 'f1', name: 'Teamwork', type: 'RATING_1_5', weight: 60, rating: 4, score: 4 },
        { fieldId: 'f2', name: 'Revenue', type: 'NUMERIC', unit: 'INR', weight: 40, target: 1000000, actual: 950000, score: 4 },
      ], finalScore: 4 });
      return HttpResponse.json(view);
    }),
  );
  renderAs(raterUser, '/reviews/r1');
  const teamwork = await screen.findByRole('radiogroup', { name: 'Rating for Teamwork' });
  await userEvent.click(within(teamwork).getByRole('radio', { name: '4' }));
  await userEvent.type(screen.getByLabelText('Actual for Revenue'), '950000');
  await userEvent.click(screen.getByRole('button', { name: 'Save marks' }));
  expect(await screen.findAllByRole('img', { name: 'Score 4 out of 5' }, { timeout: 3000 })).toHaveLength(3); // both KPIs and the final score
  expect(sent).toEqual({ rowVersion: 3, items: [
    { fieldId: 'f1', rating: 4, comment: null },
    { fieldId: 'f2', actual: 950000, comment: null },
  ] });
});

test('marks_fieldError_shownUnderField', async () => {
  serve(reviewView());
  server.use(http.put('/api/reviews/r1/marks', () => HttpResponse.json({ code: 'INPUT_MISSING',
    message: 'Set a target before entering the actual', details: [{ fieldId: 'f2' }] }, { status: 400 })));
  renderAs(raterUser, '/reviews/r1');
  await userEvent.type(await screen.findByLabelText('Actual for Revenue'), '10');
  await userEvent.click(screen.getByRole('button', { name: 'Save marks' }));
  const revenue = (await screen.findByText('Set a target before entering the actual')).closest('[data-kpi]');
  expect(revenue).toHaveAttribute('data-kpi', 'f2');
});

test('marks_staleVersion_showsNoticeAndRefetches', async () => {
  const gets = serve(reviewView());
  server.use(http.put('/api/reviews/r1/marks', () =>
    HttpResponse.json({ code: 'STALE_VERSION', message: 'Someone else changed this record' }, { status: 409 })));
  renderAs(raterUser, '/reviews/r1');
  const teamwork = await screen.findByRole('radiogroup', { name: 'Rating for Teamwork' });
  await userEvent.click(within(teamwork).getByRole('radio', { name: '2' }));
  await userEvent.click(screen.getByRole('button', { name: 'Save marks' }));
  expect(await screen.findByText('Someone else changed this')).toBeInTheDocument();
  await vi.waitFor(() => expect(gets()).toBeGreaterThanOrEqual(2));
});

test('submit_incomplete_highlightsFields', async () => {
  serve(reviewView({ items: [
    { fieldId: 'f1', name: 'Teamwork', type: 'RATING_1_5', weight: 60, rating: 4, score: 4 },
    { fieldId: 'f2', name: 'Revenue', type: 'NUMERIC', unit: 'INR', weight: 40, target: 1000000 },
  ] }));
  server.use(http.post('/api/reviews/r1/submit', () => HttpResponse.json({ code: 'MARKS_INCOMPLETE',
    message: 'Every KPI needs a mark before submitting', details: [{ fieldId: 'f2' }] }, { status: 400 })));
  renderAs(raterUser, '/reviews/r1');
  await userEvent.click(await screen.findByRole('button', { name: 'Submit for approval' }));
  expect(await screen.findByText('Every KPI needs a mark before submitting')).toBeInTheDocument();
  expect(screen.getByText('Needs a mark').closest('[data-kpi]')).toHaveAttribute('data-kpi', 'f2');
});

test('targets_adminAfterLock_asksReason', async () => {
  serve(reviewView({ viewerRoles: ['ADMIN'] }));
  const bodies: Record<string, unknown>[] = [];
  server.use(http.put('/api/reviews/r1/targets', async ({ request }) => {
    const b = (await request.json()) as Record<string, unknown>;
    bodies.push(b);
    return b.reason
      ? HttpResponse.json(reviewView({ viewerRoles: ['ADMIN'], rowVersion: 4 }))
      : HttpResponse.json({ code: 'REASON_REQUIRED', message: 'Targets are locked; give a reason for the change' }, { status: 400 });
  }));
  renderAs(adminUser, '/reviews/r1');
  const target = await screen.findByLabelText('Target for Revenue');
  await userEvent.clear(target);
  await userEvent.type(target, '1200000');
  await userEvent.click(screen.getByRole('button', { name: 'Save targets' }));
  await userEvent.type(await screen.findByLabelText(/^Reason for changing locked targets/), 'Bigger territory');
  await userEvent.click(screen.getByRole('button', { name: 'Save targets' }));
  expect(await screen.findByText('Targets saved')).toBeInTheDocument();
  expect(bodies[1]).toEqual({ rowVersion: 3, targets: [{ fieldId: 'f2', target: 1200000 }], reason: 'Bigger territory' });
});

test('employee_acknowledgesTargets', async () => {
  let view = reviewView({ viewerRoles: ['EMPLOYEE'] });
  server.use(
    http.get('/api/reviews/r1', () => HttpResponse.json(view)),
    http.post('/api/reviews/r1/acknowledge-targets', () => {
      view = reviewView({ viewerRoles: ['EMPLOYEE'], targetsAcknowledgedAt: '2027-01-10T09:30:00Z' });
      return HttpResponse.json(view);
    }),
  );
  renderAs(employeeUser, '/reviews/r1');
  await userEvent.click(await screen.findByRole('button', { name: 'Acknowledge targets' }));
  expect(await screen.findByText(/You acknowledged these targets on/)).toBeInTheDocument();
});
