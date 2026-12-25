import { useState, type FormEvent } from 'react';
import { Badge, Button, Group, Modal, Paper, Stack, Table, Text, TextInput, Title } from '@mantine/core';
import { IconAlertTriangle, IconPlus } from '@tabler/icons-react';
import { Link, useNavigate } from 'react-router-dom';
import { api, useAction, useApi } from '../api/hooks';
import { appliesTo, type CoverageRow, type TemplateView } from '../api/templates';
import { Page } from '../layout/Page';
import { StateBadge } from '../components/StateBadge';
import { ErrorAlert } from '../components/ErrorAlert';

export const TEMPLATES_KEY = ['templates'];

export function TemplatesPage() {
  const list = useApi<TemplateView[]>(TEMPLATES_KEY, '/api/templates');
  const coverage = useApi<CoverageRow[]>([...TEMPLATES_KEY, 'coverage'], '/api/templates/coverage');
  const [creating, setCreating] = useState(false);
  const uncovered = (coverage.data ?? []).filter((c) => !c.templateId);
  const visible = (list.data ?? []).filter((t) => t.status !== 'ARCHIVED');
  const archived = (list.data ?? []).filter((t) => t.status === 'ARCHIVED');

  return (
    <Page title="KPI templates"
          intro="What each role is measured on and how much each KPI counts. People get the template that matches their role and department."
          actions={<Button leftSection={<IconPlus size={16} />} onClick={() => setCreating(true)}>New template</Button>}>
      <ErrorAlert error={list.error ?? coverage.error} />
      {uncovered.length > 0 && (
        <Paper className="k-panel" p="lg" style={{ borderColor: 'var(--k-marigold)' }}>
          <Group gap="xs" mb="xs">
            <IconAlertTriangle size={18} color="var(--k-marigold)" />
            <Text fw={600}>{uncovered.length} {uncovered.length === 1 ? 'person has' : 'people have'} no KPI template</Text>
          </Group>
          <Text size="sm" c="dimmed" mb="sm">They won't get KPIs when a cycle opens. Publish a template for their role, or a company-wide one.</Text>
          <Group gap="xs">
            {uncovered.slice(0, 30).map((c) => (
              <Badge key={c.userId} variant="default" tt="none" fw={500} size="lg">
                {c.name}{c.roleTitle ? ` · ${c.roleTitle}` : ''}
              </Badge>
            ))}
          </Group>
        </Paper>
      )}
      <Paper className="k-panel" p={0} style={{ overflowX: 'auto' }}>
        <Table verticalSpacing="sm" horizontalSpacing="lg" highlightOnHover miw={640}>
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Template</Table.Th>
              <Table.Th>Applies to</Table.Th>
              <Table.Th>Version</Table.Th>
              <Table.Th>Status</Table.Th>
              <Table.Th ta="right">Weights</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {visible.map((t) => (
              <Table.Tr key={t.id}>
                <Table.Td><Text component={Link} to={`/admin/templates/${t.id}`} fw={600} size="sm" c="var(--k-ink)">{t.name}</Text></Table.Td>
                <Table.Td>{appliesTo(t)}</Table.Td>
                <Table.Td className="k-num">v{t.versionNo}</Table.Td>
                <Table.Td><StateBadge state={t.status} /></Table.Td>
                <Table.Td ta="right" className="k-num" c={t.weightTotal === 100 ? undefined : 'var(--k-marigold)'}>{t.weightTotal}%</Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
        {list.isSuccess && visible.length === 0 && (
          <Text c="dimmed" p="lg">No templates yet. Start with one for your biggest role, or a company-wide default.</Text>
        )}
      </Paper>
      {coverage.data && coverage.data.some((c) => c.templateId) && (
        <Stack gap="xs">
          <Title order={3}>Who gets which template</Title>
          <Paper className="k-panel" p={0} style={{ overflowX: 'auto' }}>
            <Table verticalSpacing="xs" horizontalSpacing="lg" miw={520}>
              <Table.Tbody>
                {coverage.data.filter((c) => c.templateId).map((c) => (
                  <Table.Tr key={c.userId}>
                    <Table.Td>{c.name}</Table.Td>
                    <Table.Td c="dimmed">{[c.roleTitle, c.department].filter(Boolean).join(', ') || '—'}</Table.Td>
                    <Table.Td>{c.templateName}</Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Paper>
        </Stack>
      )}
      {archived.length > 0 && (
        <Text size="sm" c="dimmed">
          Archived: {archived.map((t, i) => (
            <span key={t.id}>{i > 0 && ', '}<Link to={`/admin/templates/${t.id}`}>{t.name} v{t.versionNo}</Link></span>
          ))}
        </Text>
      )}
      <CreateTemplateModal opened={creating} onClose={() => setCreating(false)} />
    </Page>
  );
}

function CreateTemplateModal({ opened, onClose }: { opened: boolean; onClose: () => void }) {
  const navigate = useNavigate();
  const [f, setF] = useState({ name: '', roleTitle: '', department: '' });
  const create = useAction(
    (b: typeof f) => api<TemplateView>('/api/templates', { method: 'POST', body: {
      name: b.name.trim(), roleTitle: b.roleTitle.trim() || null, department: b.department.trim() || null } }),
    { invalidate: [TEMPLATES_KEY] },
  );
  function submit(e: FormEvent) {
    e.preventDefault();
    create.mutate(f, { onSuccess: (t) => { onClose(); setF({ name: '', roleTitle: '', department: '' }); navigate(`/admin/templates/${t.id}`); } });
  }
  return (
    <Modal opened={opened} onClose={onClose} title="New template" centered>
      <form onSubmit={submit}>
        <Stack>
          <ErrorAlert error={create.error} />
          <TextInput label="Name" required data-autofocus value={f.name} placeholder="Sales executive KPIs"
                     onChange={(e) => setF({ ...f, name: e.currentTarget.value })} />
          <TextInput label="Role title" value={f.roleTitle} description="Leave both empty for a company-wide default"
                     onChange={(e) => setF({ ...f, roleTitle: e.currentTarget.value })} />
          <TextInput label="Department" value={f.department}
                     onChange={(e) => setF({ ...f, department: e.currentTarget.value })} />
          <Group justify="flex-end">
            <Button variant="default" onClick={onClose}>Cancel</Button>
            <Button type="submit" loading={create.isPending} disabled={!f.name.trim()}>Create template</Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
