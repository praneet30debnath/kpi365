import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { server } from '../../test/server';
import { renderAs, people } from '../../test/render';

const bands = { min5: 100, min4: 90, min3: 75, min2: 50 };
const teamwork = { id: 'f1', position: 0, name: 'Teamwork', description: null, type: 'RATING_1_5', unit: null,
  unitLabel: null, weight: 60, direction: null, bands: null };
const revenue = { id: 'f2', position: 1, name: 'Revenue', description: null, type: 'NUMERIC', unit: 'INR',
  unitLabel: null, weight: 30, direction: 'HIGHER_BETTER', bands };

function template(over: Record<string, unknown> = {}) {
  return { id: 't1', familyId: 'fam', versionNo: 1, name: 'Sales KPIs', roleTitle: 'Sales', department: null,
    status: 'DRAFT', publishedAt: null, rowVersion: 4, weightTotal: 90, fields: [teamwork, revenue], ...over };
}

test('createTemplate_opensEditor', async () => {
  server.use(
    http.get('/api/templates', () => HttpResponse.json([])),
    http.get('/api/templates/coverage', () => HttpResponse.json([])),
    http.post('/api/templates', () => HttpResponse.json(template({ name: 'Ops KPIs', fields: [], weightTotal: 0 }), { status: 201 })),
    http.get('/api/templates/t1', () => HttpResponse.json(template({ name: 'Ops KPIs', fields: [], weightTotal: 0 }))),
  );
  renderAs(people.admin, '/admin/templates');
  await userEvent.click(await screen.findByRole('button', { name: 'New template' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.type(within(dialog).getByLabelText(/^Name/), 'Ops KPIs');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Create template' }));
  expect(await screen.findByRole('heading', { name: 'Ops KPIs' })).toBeInTheDocument();
  expect(screen.getByText(/Add the KPIs people in this role are measured on/)).toBeInTheDocument();
});

test('weightTotal_showsAndBlocksPublish', async () => {
  server.use(http.get('/api/templates/t1', () => HttpResponse.json(template())));
  renderAs(people.admin, '/admin/templates/t1');
  expect(await screen.findByText('90 / 100')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: 'Publish' })).toBeDisabled();
  await userEvent.clear(screen.getByLabelText('Weight of Revenue'));
  await userEvent.type(screen.getByLabelText('Weight of Revenue'), '40');
  expect(screen.getByText('100 / 100')).toBeInTheDocument();
  // unsaved changes must be saved before publishing
  expect(screen.getByRole('button', { name: 'Publish' })).toBeDisabled();
});

test('saveFields_sendsAllFields', async () => {
  let sent: { rowVersion: number; fields: Record<string, unknown>[] } | undefined;
  server.use(
    http.get('/api/templates/t1', () => HttpResponse.json(template())),
    http.put('/api/templates/t1/fields', async ({ request }) => {
      sent = (await request.json()) as typeof sent;
      return HttpResponse.json(template({ rowVersion: 5, weightTotal: 100 }));
    }),
  );
  renderAs(people.admin, '/admin/templates/t1');
  await userEvent.click(await screen.findByRole('button', { name: 'Add KPI' }));
  const names = screen.getAllByLabelText(/^KPI name/);
  await userEvent.type(names[2], 'Training done');
  await userEvent.click(screen.getByRole('button', { name: 'Save KPIs' }));
  await screen.findByText('KPIs saved');
  expect(sent?.rowVersion).toBe(4);
  expect(sent?.fields).toEqual([
    { name: 'Teamwork', description: null, type: 'RATING_1_5', weight: 60 },
    { name: 'Revenue', description: null, type: 'NUMERIC', weight: 30, unit: 'INR', unitLabel: null,
      direction: 'HIGHER_BETTER', bands },
    { name: 'Training done', description: null, type: 'RATING_1_5', weight: 10 },
  ]);
});

test('saveFields_rowError_shownOnThatKpi', async () => {
  server.use(
    http.get('/api/templates/t1', () => HttpResponse.json(template())),
    http.put('/api/templates/t1/fields', () => HttpResponse.json({ code: 'VALIDATION_FAILED', message: 'Some fields are invalid',
      details: [{ index: 1, field: 'bands', message: 'band thresholds must go down from score 5 to score 2' }] }, { status: 400 })),
  );
  renderAs(people.admin, '/admin/templates/t1');
  await userEvent.clear(await screen.findByLabelText(/^Score 4 from/));
  await userEvent.type(screen.getByLabelText(/^Score 4 from/), '120');
  await userEvent.click(screen.getByRole('button', { name: 'Save KPIs' }));
  expect(await screen.findByText('band thresholds must go down from score 5 to score 2')).toBeInTheDocument();
});

test('publish_conflict_showsServerMessage', async () => {
  server.use(
    http.get('/api/templates/t1', () => HttpResponse.json(template({ weightTotal: 100, fields: [teamwork, { ...revenue, weight: 40 }] }))),
    http.post('/api/templates/t1/publish', () => HttpResponse.json({ code: 'TEMPLATE_KEY_CONFLICT',
      message: 'Another template is already published for this role and department' }, { status: 409 })),
  );
  renderAs(people.admin, '/admin/templates/t1');
  await userEvent.click(await screen.findByRole('button', { name: 'Publish' }));
  const dialog = await screen.findByRole('dialog');
  await userEvent.click(within(dialog).getByRole('button', { name: 'Publish' }));
  expect(await screen.findByText('Another template is already published for this role and department')).toBeInTheDocument();
});

test('published_isReadOnly_withNewVersion', async () => {
  server.use(
    http.get('/api/templates/t1', () => HttpResponse.json(template({ status: 'PUBLISHED', weightTotal: 100,
      fields: [teamwork, { ...revenue, weight: 40 }] }))),
    http.post('/api/templates/t1/new-version', () => HttpResponse.json(template({ id: 't2', versionNo: 2 }), { status: 201 })),
    http.get('/api/templates/t2', () => HttpResponse.json(template({ id: 't2', versionNo: 2 }))),
  );
  renderAs(people.admin, '/admin/templates/t1');
  expect(await screen.findByText('Teamwork')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: 'Save KPIs' })).not.toBeInTheDocument();
  expect(screen.queryAllByLabelText(/^KPI name/)).toHaveLength(0);
  await userEvent.click(screen.getByRole('button', { name: 'Edit as new version' }));
  expect(await screen.findByText(/Version 2/)).toBeInTheDocument();
  expect(screen.getAllByLabelText(/^KPI name/)).toHaveLength(2);
});

test('preview_showsServerScores', async () => {
  let sent: unknown;
  server.use(
    http.get('/api/templates/t1', () => HttpResponse.json(template({ weightTotal: 100, fields: [teamwork, { ...revenue, weight: 40 }] }))),
    http.post('/api/templates/t1/preview-score', async ({ request }) => {
      sent = await request.json();
      return HttpResponse.json({ fields: [{ fieldId: 'f1', name: 'Teamwork', achievementPercent: null, score: 4 },
        { fieldId: 'f2', name: 'Revenue', achievementPercent: 85, score: 3 }], finalScore: 3.6 });
    }),
  );
  renderAs(people.admin, '/admin/templates/t1');
  await userEvent.click(await screen.findByRole('button', { name: 'Try a score' }));
  const panel = await screen.findByRole('dialog');
  await userEvent.click(within(panel).getByRole('radio', { name: '4' }));
  await userEvent.type(within(panel).getByLabelText('Actual for Revenue'), '850000');
  await userEvent.type(within(panel).getByLabelText('Target for Revenue'), '1000000');
  await userEvent.click(within(panel).getByRole('button', { name: 'Work out the score' }));
  expect(await within(panel).findByRole('img', { name: 'Score 3.6 out of 5' })).toBeInTheDocument();
  expect(within(panel).getByText('85% of target')).toBeInTheDocument();
  expect(sent).toEqual({ inputs: { f1: { rating: 4 }, f2: { actual: 850000, target: 1000000 } } });
});

test('coverage_listsUncovered', async () => {
  server.use(
    http.get('/api/templates', () => HttpResponse.json([{ ...template({ status: 'PUBLISHED' }), fields: null }])),
    http.get('/api/templates/coverage', () => HttpResponse.json([
      { userId: 'u1', name: 'Asha Rao', roleTitle: 'Sales', department: null, templateId: 't1', templateName: 'Sales KPIs' },
      { userId: 'u2', name: 'Dev Patel', roleTitle: 'Ops', department: 'North', templateId: null, templateName: null },
    ])),
  );
  renderAs(people.admin, '/admin/templates');
  expect(await screen.findByText('1 person has no KPI template')).toBeInTheDocument();
  expect(screen.getByText(/Dev Patel/)).toBeInTheDocument();
  expect(screen.getAllByRole('cell', { name: /Sales KPIs/ })).toHaveLength(2); // in the list and in who-gets-which
});
