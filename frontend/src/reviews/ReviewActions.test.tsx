import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../../test/server';
import { renderAs } from '../../test/render';
import { adminUser, bossUser, employeeUser, reviewView } from '../../test/reviewFixture';

const scored = [
  { fieldId: 'f1', name: 'Teamwork', type: 'RATING_1_5', weight: 60, rating: 4, score: 4 },
  { fieldId: 'f2', name: 'Revenue', type: 'NUMERIC', unit: 'INR', weight: 40, target: 1000000, actual: 1000000, score: 5 },
];
const chain = (first: string, second = 'PENDING') => [
  { seq: 1, approver: { id: 'u-boss', name: 'Sunita Menon' }, decision: first },
  { seq: 2, approver: { id: 'u-ceo', name: 'Vikram Shah' }, decision: second },
];

function serve(view: Record<string, unknown>) {
  server.use(http.get('/api/reviews/r1', () => HttpResponse.json(view)));
}

function record(path: string, reply: () => Response = () => HttpResponse.json(reviewView())) {
  const bodies: unknown[] = [];
  server.use(http.post(`/api/reviews/r1/${path}`, async ({ request }) => {
    bodies.push(await request.json().catch(() => null));
    return reply();
  }));
  return bodies;
}

test('approver_currentStep_canApprove', async () => {
  serve(reviewView({ state: 'IN_APPROVAL', items: scored, finalScore: 4.4, viewerRoles: ['APPROVER', 'ANCESTOR'], approvals: chain('PENDING') }));
  const bodies = record('approve');
  renderAs(bossUser, '/reviews/r1');
  expect(await screen.findByText('Waiting for you')).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Approve' }));
  await screen.findByText('Approved');
  expect(bodies).toEqual([{ rowVersion: 3 }]);
});

test('approver_notCurrentStep_noButtons', async () => {
  const ceo = { ...bossUser, id: 'u-ceo', name: 'Vikram Shah' };
  serve(reviewView({ state: 'IN_APPROVAL', items: scored, viewerRoles: ['APPROVER', 'ANCESTOR'], approvals: chain('PENDING') }));
  renderAs(ceo, '/reviews/r1');
  expect(await screen.findByText('Sunita Menon')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
  expect(screen.getByText(/You approve after Sunita Menon/)).toBeInTheDocument();
});

test('sendBack_requiresComment', async () => {
  serve(reviewView({ state: 'IN_APPROVAL', items: scored, viewerRoles: ['APPROVER'], approvals: chain('PENDING') }));
  const bodies = record('send-back');
  renderAs(bossUser, '/reviews/r1');
  const sendBack = await screen.findByRole('button', { name: 'Send back' });
  expect(sendBack).toBeDisabled();
  await userEvent.type(screen.getByLabelText(/^Comment for the rater/), 'Revenue number looks off');
  await userEvent.click(sendBack);
  await screen.findByText('Sent back to the rater');
  expect(bodies).toEqual([{ rowVersion: 3, comment: 'Revenue number looks off' }]);
});

test('approve_doubleClick_oneRequest', async () => {
  serve(reviewView({ state: 'IN_APPROVAL', items: scored, viewerRoles: ['APPROVER'], approvals: chain('PENDING') }));
  const bodies = record('approve', () => new Promise<Response>((res) => setTimeout(() => res(HttpResponse.json(reviewView())), 150)) as unknown as Response);
  renderAs(bossUser, '/reviews/r1');
  await userEvent.dblClick(await screen.findByRole('button', { name: 'Approve' }));
  await screen.findByText('Approved');
  expect(bodies).toHaveLength(1);
});

test('employee_rated_acceptOrChallenge', async () => {
  serve(reviewView({ state: 'RATED', items: scored, finalScore: 4.4, viewerRoles: ['EMPLOYEE'],
    ratedAt: '2027-03-28T10:00:00Z', challengeDeadline: '2099-04-04T10:00:00Z' }));
  const accepts = record('accept');
  const challenges = record('challenge');
  renderAs(employeeUser, '/reviews/r1');
  expect(await screen.findByText(/Respond by/)).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Raise a challenge' }));
  const reason = screen.getByLabelText(/^Why you disagree/);
  await userEvent.type(reason, 'My revenue was 120% of target');
  await userEvent.click(screen.getByRole('button', { name: 'Send challenge' }));
  await screen.findByText('Challenge sent to HR');
  expect(challenges).toEqual([{ rowVersion: 3, reason: 'My revenue was 120% of target' }]);
  await userEvent.click(screen.getByRole('button', { name: 'Accept rating' }));
  await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Accept rating' }));
  await screen.findByText('Rating accepted');
  expect(accepts).toEqual([{ rowVersion: 3 }]);
});

test('admin_decideRevised_sendsItems', async () => {
  serve(reviewView({ state: 'DISPUTED', items: scored, finalScore: 4.4, viewerRoles: ['ADMIN'], challengeUsed: true,
    dispute: { reason: 'Revenue was higher', createdAt: '2027-03-30T10:00:00Z', skipLevel: { id: 'u-boss', name: 'Sunita Menon' },
      skipLevelComment: 'I think she is right' } }));
  const bodies = record('dispute/decide');
  renderAs(adminUser, '/reviews/r1');
  expect(await screen.findByText('I think she is right')).toBeInTheDocument();
  await userEvent.click(screen.getByRole('radio', { name: 'Revise the rating' }));
  const revenue = screen.getByLabelText('Revised actual for Revenue');
  await userEvent.clear(revenue);
  await userEvent.type(revenue, '1200000');
  await userEvent.type(screen.getByLabelText(/^Decision note/), 'Finance confirmed 120%');
  await userEvent.click(screen.getByRole('button', { name: 'Decide' }));
  await screen.findByText('Decision saved. The rating is final.');
  expect(bodies).toEqual([{ rowVersion: 3, outcome: 'REVISED', comment: 'Finance confirmed 120%', items: [
    { fieldId: 'f1', rating: 4 }, { fieldId: 'f2', actual: 1200000 }] }]);
});

test('admin_conflict_showsMessage', async () => {
  serve(reviewView({ state: 'DISPUTED', items: scored, viewerRoles: ['ADMIN', 'APPROVER'], challengeUsed: true,
    dispute: { reason: 'x', createdAt: '2027-03-30T10:00:00Z' } }));
  record('dispute/decide', () => HttpResponse.json({ code: 'CONFLICT_OF_INTEREST',
    message: 'You rated or approved this review, so another Admin has to decide it' }, { status: 403 }));
  renderAs(adminUser, '/reviews/r1');
  await userEvent.type(await screen.findByLabelText(/^Decision note/), 'ok');
  await userEvent.click(screen.getByRole('button', { name: 'Decide' }));
  expect(await screen.findByText('You rated or approved this review, so another Admin has to decide it')).toBeInTheDocument();
});

test('admin_reopen_needsReason', async () => {
  serve(reviewView({ state: 'FINAL', items: scored, finalScore: 4.4, viewerRoles: ['ADMIN'] }));
  const bodies = record('reopen');
  renderAs(adminUser, '/reviews/r1');
  await userEvent.click(await screen.findByRole('button', { name: 'Reopen review' }));
  const dialog = await screen.findByRole('dialog');
  const go = within(dialog).getByRole('button', { name: 'Reopen' });
  expect(go).toBeDisabled();
  await userEvent.type(within(dialog).getByLabelText(/^Reason/), 'Wrong target was used');
  await userEvent.click(go);
  await screen.findByText('Reopened. The rater has been told.');
  expect(bodies).toEqual([{ rowVersion: 3, reason: 'Wrong target was used' }]);
});
