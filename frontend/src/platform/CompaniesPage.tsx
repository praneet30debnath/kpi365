import { useState, type FormEvent } from 'react';
import { Button, Group, Modal, Paper, Stack, Table, Text, TextInput } from '@mantine/core';
import { useMediaQuery } from '@mantine/hooks';
import { IconPlus } from '@tabler/icons-react';
import { api, useAction, useApi } from '../api/hooks';
import type { CompanySummary, CreatedCompany } from '../api/platform';
import { Page } from '../layout/Page';
import { StateBadge } from '../components/StateBadge';
import { ConfirmButton } from '../components/ConfirmButton';
import { ErrorAlert } from '../components/ErrorAlert';
import { TablePanel } from '../components/TablePanel';

const KEY = ['platform', 'companies'];

export function CompaniesPage() {
  const companies = useApi<CompanySummary[]>(KEY, '/api/platform/companies');
  const [creating, setCreating] = useState(false);
  const phone = useMediaQuery('(max-width: 48em)');
  const [adminFor, setAdminFor] = useState<CompanySummary | null>(null);
  const setStatus = useAction(
    ({ id, action }: { id: string; action: 'suspend' | 'reactivate' }) =>
      api(`/api/platform/companies/${id}/${action}`, { method: 'POST' }),
    { invalidate: [KEY], success: (_r) => 'Company updated' },
  );

  return (
    <Page title="Companies" intro="Every company on KPI365. Each one starts with an Admin you invite here."
          actions={<Button leftSection={<IconPlus size={16} />} onClick={() => setCreating(true)}>New company</Button>}>
      <ErrorAlert error={companies.error ?? setStatus.error} />
      {phone ? (
        <Stack gap="sm">
          {(companies.data ?? []).map((c) => (
            <Paper key={c.id} className="k-panel" p="md" data-company-card>
              <Group justify="space-between" wrap="nowrap" mb="xs">
                <Text fw={650}>{c.name}</Text>
                <StateBadge state={c.status} />
              </Group>
              <Text size="sm" c="dimmed" mb="sm" className="k-num">
                {c.userCount} {c.userCount === 1 ? 'person' : 'people'} · joined {new Date(c.createdAt).toLocaleDateString()}
              </Text>
              <CompanyActions company={c} busy={setStatus.isPending} onAdmin={() => setAdminFor(c)}
                              onStatus={(action) => setStatus.mutate({ id: c.id, action })} justify="flex-start" />
            </Paper>
          ))}
          {companies.data?.length === 0 && <Text c="dimmed">No companies yet. Create the first one and invite its Admin.</Text>}
        </Stack>
      ) : (
        <TablePanel>
          <Table verticalSpacing="sm" horizontalSpacing="lg" highlightOnHover>
            <Table.Thead>
              <Table.Tr>
                <Table.Th>Company</Table.Th>
                <Table.Th>Status</Table.Th>
                <Table.Th ta="right">People</Table.Th>
                <Table.Th>Joined</Table.Th>
                <Table.Th />
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {(companies.data ?? []).map((c) => (
                <Table.Tr key={c.id}>
                  <Table.Td fw={600}>{c.name}</Table.Td>
                  <Table.Td><StateBadge state={c.status} /></Table.Td>
                  <Table.Td ta="right" className="k-num">{c.userCount}</Table.Td>
                  <Table.Td c="dimmed">{new Date(c.createdAt).toLocaleDateString()}</Table.Td>
                  <Table.Td>
                    <CompanyActions company={c} busy={setStatus.isPending} onAdmin={() => setAdminFor(c)}
                                    onStatus={(action) => setStatus.mutate({ id: c.id, action })} justify="flex-end" />
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
          {companies.data?.length === 0 && (
            <Text c="dimmed" p="lg">No companies yet. Create the first one and invite its Admin.</Text>
          )}
        </TablePanel>
      )}
      <CreateCompanyModal opened={creating} onClose={() => setCreating(false)} />
      <AddAdminModal company={adminFor} onClose={() => setAdminFor(null)} />
    </Page>
  );
}

/** Add Admin and Suspend / Reactivate, shared by the table row and the phone card. */
function CompanyActions({ company: c, busy, onAdmin, onStatus, justify }: {
  company: CompanySummary;
  busy: boolean;
  onAdmin: () => void;
  onStatus: (action: 'suspend' | 'reactivate') => void;
  justify: 'flex-start' | 'flex-end';
}) {
  return (
    <Group gap="xs" justify={justify} wrap="nowrap">
      <Button size="xs" variant="subtle" onClick={onAdmin}>Add Admin</Button>
      {c.status === 'ACTIVE' ? (
        <ConfirmButton size="xs" variant="subtle" color="red" aria-label={`Suspend ${c.name}`}
                       question={`Suspend ${c.name}?`} confirmLabel="Suspend"
                       explanation="Nobody at this company can sign in until you reactivate it. Their data stays as it is."
                       disabled={busy} onConfirm={() => onStatus('suspend')}>
          Suspend
        </ConfirmButton>
      ) : (
        <Button size="xs" variant="subtle" disabled={busy} onClick={() => onStatus('reactivate')}>Reactivate</Button>
      )}
    </Group>
  );
}

function CreateCompanyModal({ opened, onClose }: { opened: boolean; onClose: () => void }) {
  const [form, setForm] = useState({ name: '', adminName: '', adminEmail: '' });
  const create = useAction(
    (body: typeof form) => api<CreatedCompany>('/api/platform/companies', { method: 'POST', body }),
    { invalidate: [KEY], success: (c) => `${c.name} created. Invite ready for ${c.admin.email}.` },
  );
  function submit(e: FormEvent) {
    e.preventDefault();
    create.mutate(
      { name: form.name.trim(), adminName: form.adminName.trim(), adminEmail: form.adminEmail.trim() },
      { onSuccess: () => { setForm({ name: '', adminName: '', adminEmail: '' }); onClose(); } },
    );
  }
  const ready = form.name.trim() && form.adminName.trim() && form.adminEmail.includes('@');
  return (
    <Modal opened={opened} onClose={onClose} title="New company" centered>
      <form onSubmit={submit}>
        <Stack>
          <ErrorAlert error={create.error} />
          <TextInput label="Company name" required value={form.name} data-autofocus
                     onChange={(e) => setForm({ ...form, name: e.currentTarget.value })} />
          <TextInput label="First Admin's name" required value={form.adminName}
                     onChange={(e) => setForm({ ...form, adminName: e.currentTarget.value })} />
          <TextInput label="First Admin's email" type="email" required value={form.adminEmail}
                     description="They get an email to set their password."
                     onChange={(e) => setForm({ ...form, adminEmail: e.currentTarget.value })} />
          <Group justify="flex-end">
            <Button variant="default" onClick={onClose}>Cancel</Button>
            <Button type="submit" loading={create.isPending} disabled={!ready}>Create company</Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}

function AddAdminModal({ company, onClose }: { company: CompanySummary | null; onClose: () => void }) {
  const [userId, setUserId] = useState('');
  const grant = useAction(
    (v: { id: string; userId: string }) => api(`/api/platform/companies/${v.id}/admins`, { method: 'POST', body: { userId: v.userId } }),
    { invalidate: [KEY], success: 'Admin added' },
  );
  return (
    <Modal opened={company !== null} onClose={onClose} title={`Add an Admin to ${company?.name ?? ''}`} centered>
      <Stack>
        <Text size="sm">
          Use this when a company has no Admin left who can decide disputes. Paste the person's user id; the company's
          Admins can see it on their Employees page.
        </Text>
        <ErrorAlert error={grant.error} />
        <TextInput label="User id" value={userId} onChange={(e) => setUserId(e.currentTarget.value.trim())} />
        <Group justify="flex-end">
          <Button variant="default" onClick={onClose}>Cancel</Button>
          <Button loading={grant.isPending} disabled={!userId || !company}
                  onClick={() => company && grant.mutate({ id: company.id, userId }, { onSuccess: () => { setUserId(''); onClose(); } })}>
            Add Admin
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}
