/** Regressions from the final review of the frontend. Each test failed before its fix. */
import { act, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../test/server';
import { renderAs, renderWithProviders, people } from '../test/render';
import { adminUser, raterUser, reviewView } from '../test/reviewFixture';
import { api, setAccessToken, onSessionLost } from './api/client';
import { ConfirmButton } from './components/ConfirmButton';
import { scoreInk } from './theme';

// I-1: saving targets must not wipe unsaved marks (and the reverse)
test('saveTargets_keepsUnsavedMarks', async () => {
  let view = reviewView();
  server.use(
    http.get('/api/reviews/r1', () => HttpResponse.json(view)),
    http.put('/api/reviews/r1/targets', () => {
      view = reviewView({ rowVersion: 4, items: [view.items[0], { ...view.items[1], target: 1200000 }] });
      return HttpResponse.json(view);
    }),
  );
  renderAs(raterUser, '/reviews/r1');
  const teamwork = await screen.findByRole('radiogroup', { name: 'Rating for Teamwork' });
  await userEvent.click(within(teamwork).getByRole('radio', { name: '4' }));
  const target = screen.getByLabelText('Target for Revenue');
  await userEvent.clear(target);
  await userEvent.type(target, '1200000');
  await userEvent.click(screen.getByRole('button', { name: 'Save targets' }));
  await screen.findByText('Targets saved');
  await vi.waitFor(() => expect(screen.getByLabelText('Target for Revenue')).toHaveValue('₹12,00,000'));
  expect(within(screen.getByRole('radiogroup', { name: 'Rating for Teamwork' })).getByRole('radio', { name: '4' }))
    .toHaveAttribute('aria-checked', 'true');
});

// I-2: a submit that fails after its inner save must not leave a stale rowVersion behind
test('submitFailsThenRetry_usesNewRowVersion', async () => {
  let version = 3;
  const items = () => [
    { fieldId: 'f1', name: 'Teamwork', type: 'RATING_1_5', weight: 60, rating: 4, score: 4 },
    { fieldId: 'f2', name: 'Revenue', type: 'NUMERIC', unit: 'INR', weight: 40, target: 1000000 },
  ];
  server.use(
    http.get('/api/reviews/r1', () => HttpResponse.json(reviewView({ rowVersion: version }))),
    http.put('/api/reviews/r1/marks', async ({ request }) => {
      const b = (await request.json()) as { rowVersion: number };
      if (b.rowVersion !== version) return HttpResponse.json({ code: 'STALE_VERSION', message: 'stale' }, { status: 409 });
      version++;
      return HttpResponse.json(reviewView({ rowVersion: version, items: items() }));
    }),
    http.post('/api/reviews/r1/submit', async ({ request }) => {
      const b = (await request.json()) as { rowVersion: number };
      if (b.rowVersion !== version) return HttpResponse.json({ code: 'STALE_VERSION', message: 'stale' }, { status: 409 });
      return HttpResponse.json({ code: 'MARKS_INCOMPLETE', message: 'Every KPI needs a mark before submitting', details: [{ fieldId: 'f2' }] }, { status: 400 });
    }),
  );
  renderAs(raterUser, '/reviews/r1');
  const teamwork = await screen.findByRole('radiogroup', { name: 'Rating for Teamwork' });
  await userEvent.click(within(teamwork).getByRole('radio', { name: '4' }));
  await userEvent.click(screen.getByRole('button', { name: 'Submit for approval' }));
  await screen.findByText('Every KPI needs a mark before submitting');
  await userEvent.type(screen.getByLabelText('Actual for Revenue'), '900000');
  await userEvent.click(screen.getByRole('button', { name: 'Submit for approval' }));
  await screen.findAllByText('Every KPI needs a mark before submitting');
  expect(screen.queryByText('Someone else changed this')).not.toBeInTheDocument();
  expect(version).toBe(5); // both saves went through
});

// I-3: saving template details must not discard unsaved KPI edits
test('templateSaveDetails_keepsUnsavedKpis', async () => {
  const field = { id: 'f1', position: 0, name: 'Teamwork', description: null, type: 'RATING_1_5', unit: null, unitLabel: null,
    weight: 60, direction: null, bands: null };
  let t = { id: 't1', familyId: 'fam', versionNo: 1, name: 'Sales KPIs', roleTitle: 'Sales', department: null, status: 'DRAFT',
    publishedAt: null, rowVersion: 4, weightTotal: 60, fields: [field] };
  server.use(
    http.get('/api/templates/t1', () => HttpResponse.json(t)),
    http.patch('/api/templates/t1', async ({ request }) => {
      const b = (await request.json()) as { name: string };
      t = { ...t, name: b.name, rowVersion: 5 };
      return HttpResponse.json(t);
    }),
  );
  renderAs(people.admin, '/admin/templates/t1');
  const weight = await screen.findByLabelText('Weight of Teamwork');
  await userEvent.clear(weight);
  await userEvent.type(weight, '100');
  const name = screen.getAllByLabelText(/^Name/)[0];
  await userEvent.clear(name);
  await userEvent.type(name, 'Sales team KPIs');
  await userEvent.click(screen.getByRole('button', { name: 'Save details' }));
  expect(await screen.findByRole('heading', { name: 'Sales team KPIs' })).toBeInTheDocument();
  expect(screen.getByLabelText('Weight of Teamwork')).toHaveValue('100%');
  expect(screen.getByRole('button', { name: 'Save KPIs' })).toBeEnabled();
});

// I-4: after a conflict, retrying from the same open form must use the reloaded version
test('employeeEdit_retryAfterConflict_usesReloadedVersion', async () => {
  let version = 3;
  const person = () => ({ id: 'u-asha', name: 'Asha Rao', email: 'asha@acme.com', isAdmin: false, managerId: null, managerName: null,
    roleTitle: 'Sales', department: 'West', status: 'ACTIVE', directReportCount: 0, version });
  const sent: number[] = [];
  server.use(
    http.get('/api/users', () => HttpResponse.json([person()])),
    http.patch('/api/users/u-asha', async ({ request }) => {
      const b = (await request.json()) as { version: number };
      sent.push(b.version);
      if (sent.length === 1) {
        version = 4; // someone else saved meanwhile
        return HttpResponse.json({ code: 'STALE_VERSION', message: 'stale' }, { status: 409 });
      }
      return b.version === version ? HttpResponse.json(person()) : HttpResponse.json({ code: 'STALE_VERSION', message: 'stale' }, { status: 409 });
    }),
  );
  renderAs(people.admin, '/admin/employees');
  await userEvent.click(await screen.findByRole('button', { name: 'Edit Asha Rao' }));
  const drawer = await screen.findByRole('dialog');
  await userEvent.click(within(drawer).getByRole('button', { name: 'Save changes' }));
  await screen.findByText('Someone else changed this');
  await userEvent.click(within(drawer).getByRole('button', { name: 'Save changes' }));
  await screen.findByText('Saved');
  expect(sent).toEqual([3, 4]);
});

test('cycleFix_retryAfterConflict_usesReloadedVersion', async () => {
  let rowVersion = 0;
  const sent: number[] = [];
  const day = (o: number) => new Date(Date.now() + o * 86400000).toISOString().slice(0, 10);
  server.use(
    http.get('/api/cycles/cy1', () => HttpResponse.json({ id: 'cy1', name: 'Q1', startDate: day(-5), endDate: day(80), targetLockDate: day(5),
      ratingDeadline: day(60), status: 'OPEN', approvalLevels: 2, challengeWindowDays: 7, openedAt: null, closedAt: null, rowVersion: 1 })),
    http.get('/api/cycles/cy1/overview', () => HttpResponse.json({ counts: { DRAFT: 1 }, needsRater: 1, needsTemplate: 0, overdue: 0 })),
    http.get('/api/cycles/cy1/reviews', () => HttpResponse.json([{ id: 'r1', cycleId: 'cy1', cycleName: 'Q1',
      employee: { id: 'u-asha', name: 'Asha Rao' }, templateId: 't1', state: 'DRAFT', round: 1, rowVersion }])),
    http.get('/api/users', () => HttpResponse.json([{ id: 'u-ravi', name: 'Ravi Kumar', email: 'r@a.c', status: 'ACTIVE', isAdmin: false,
      managerId: null, managerName: null, roleTitle: null, department: null, directReportCount: 0, version: 0 }])),
    http.put('/api/reviews/r1/rater', async ({ request }) => {
      const b = (await request.json()) as { rowVersion: number };
      sent.push(b.rowVersion);
      if (sent.length === 1) {
        rowVersion = 1;
        return HttpResponse.json({ code: 'STALE_VERSION', message: 'stale' }, { status: 409 });
      }
      return HttpResponse.json({});
    }),
  );
  renderAs(people.admin, '/admin/cycles/cy1');
  await userEvent.click(await screen.findByRole('button', { name: 'Assign rater for Asha Rao' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.click(within(dialog).getByRole('textbox', { name: /^Rater/ }));
  await userEvent.click(await screen.findByRole('option', { name: 'Ravi Kumar' }));
  await userEvent.click(within(dialog).getByRole('button', { name: 'Assign rater' }));
  await screen.findByText('Someone else changed this');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Assign rater' }));
  await screen.findByText('Rater assigned');
  expect(sent).toEqual([0, 1]);
});

// Re-graded: another tab rotating the refresh cookie first must not sign this tab out
test('refreshRaceWithAnotherTab_retriesOnce', async () => {
  setAccessToken('old');
  const lost = vi.fn();
  onSessionLost(lost);
  let refreshes = 0;
  server.use(
    http.get('/api/thing', ({ request }) => request.headers.get('authorization') === 'Bearer new'
      ? HttpResponse.json({ ok: true }) : HttpResponse.json({ code: 'UNAUTHENTICATED', message: 'expired' }, { status: 401 })),
    http.post('/api/auth/refresh', () => (++refreshes === 1
      ? HttpResponse.json({ code: 'UNAUTHENTICATED', message: 'used' }, { status: 401 }) // the other tab won
      : HttpResponse.json({ accessToken: 'new', user: adminUser }))),
  );
  expect(await api('/api/thing')).toEqual({ ok: true });
  expect(lost).not.toHaveBeenCalled();
  expect(refreshes).toBe(2);
});

// Re-graded: confirming twice in the closing dialog must act once
test('confirmButton_doubleConfirm_actsOnce', async () => {
  const onConfirm = vi.fn();
  renderWithProviders(<ConfirmButton question="Publish?" confirmLabel="Publish" onConfirm={onConfirm}>Publish</ConfirmButton>);
  await userEvent.click(screen.getByRole('button', { name: 'Publish' }));
  const go = within(await screen.findByRole('dialog')).getByRole('button', { name: 'Publish' });
  await act(async () => { go.click(); go.click(); });
  expect(onConfirm).toHaveBeenCalledTimes(1);
});

// Re-graded: clearing a target must clear it, not silently keep it
test('clearTarget_sendsNull', async () => {
  server.use(http.get('/api/reviews/r1', () => HttpResponse.json(reviewView({ viewerRoles: ['RATER'] }))));
  let sent: unknown;
  server.use(http.put('/api/reviews/r1/targets', async ({ request }) => {
    sent = await request.json();
    return HttpResponse.json(reviewView({ rowVersion: 4 }));
  }));
  renderAs(raterUser, '/reviews/r1');
  await userEvent.clear(await screen.findByLabelText('Target for Revenue'));
  await userEvent.click(screen.getByRole('button', { name: 'Save targets' }));
  await screen.findByText('Targets saved');
  expect(sent).toEqual({ rowVersion: 3, targets: [{ fieldId: 'f2', target: null }] });
});

// Re-graded: text on score colours must stay readable (WCAG AA)
test('scoreInk_darkOnLightTiles', () => {
  expect(scoreInk(3)).toBe('#1B2440');
  expect(scoreInk(4)).toBe('#1B2440');
  expect(scoreInk(1)).toBe('#FFFFFF');
  expect(scoreInk(5)).toBe('#FFFFFF');
});
