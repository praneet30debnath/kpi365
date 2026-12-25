import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../../test/server';
import { renderAs, people } from '../../test/render';

test('report_fieldColumns_andDownload', async () => {
  let downloaded = false;
  server.use(
    http.get('/api/cycles/cy1', () => HttpResponse.json({ id: 'cy1', name: 'Q1 2027', startDate: '2027-01-01', endDate: '2027-03-31',
      targetLockDate: '2027-01-15', ratingDeadline: '2027-03-31', status: 'OPEN', approvalLevels: 2, challengeWindowDays: 7,
      openedAt: null, closedAt: null, rowVersion: 1 })),
    http.get('/api/cycles/cy1/report', () => HttpResponse.json([
      { employee: { id: 'u1', name: 'Asha Rao', email: 'asha@acme.com' }, roleTitle: 'Sales', department: null,
        rater: { id: 'u2', name: 'Ravi Kumar' }, state: 'FINAL', finalScore: 4.4,
        items: [{ field: 'Teamwork', score: 4 }, { field: 'Revenue', score: 5 }] },
      { employee: { id: 'u3', name: 'Dev Patel', email: 'dev@acme.com' }, roleTitle: 'Ops', department: 'North',
        state: 'DRAFT', items: [{ field: 'Uptime', score: null }] },
    ])),
    http.get('/api/cycles/cy1/report.csv', () => {
      downloaded = true;
      return new HttpResponse('x', { headers: { 'Content-Type': 'text/csv' } });
    }),
  );
  renderAs(people.admin, '/admin/cycles/cy1/report');
  expect(await screen.findByRole('columnheader', { name: 'Teamwork' })).toBeInTheDocument();
  expect(screen.getByRole('columnheader', { name: 'Revenue' })).toBeInTheDocument();
  expect(screen.getByRole('columnheader', { name: 'Uptime' })).toBeInTheDocument();
  expect(screen.getByRole('img', { name: 'Score 4.4 out of 5' })).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: 'Download CSV' }));
  await vi.waitFor(() => expect(downloaded).toBe(true));
});
