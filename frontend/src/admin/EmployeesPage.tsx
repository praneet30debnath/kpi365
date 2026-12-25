import { useMemo, useState } from 'react';
import { Button, Group, SegmentedControl, Table, Text, TextInput, UnstyledButton } from '@mantine/core';
import { IconFileUpload, IconPlus, IconSearch } from '@tabler/icons-react';
import { useApi } from '../api/hooks';
import { USERS_KEY, type Employee } from '../api/users';
import { Page } from '../layout/Page';
import { StateBadge } from '../components/StateBadge';
import { ErrorAlert } from '../components/ErrorAlert';
import { TablePanel } from '../components/TablePanel';
import { CsvUpload } from '../components/CsvUpload';
import { EmployeeForm } from './EmployeeForm';
import classes from './EmployeesPage.module.css';

type Filter = 'current' | 'INVITED' | 'DEACTIVATED' | 'all';

export function EmployeesPage() {
  const users = useApi<Employee[]>(USERS_KEY, '/api/users');
  const [filter, setFilter] = useState<Filter>('current');
  const [query, setQuery] = useState('');
  const [editing, setEditing] = useState<Employee | null>(null);
  const [adding, setAdding] = useState(false);
  const [importing, setImporting] = useState(false);

  const rows = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (users.data ?? [])
      .filter((u) => filter === 'all' || (filter === 'current' ? u.status !== 'DEACTIVATED' : u.status === filter))
      .filter((u) => !q || [u.name, u.email, u.roleTitle, u.department, u.managerName]
        .some((v) => v?.toLowerCase().includes(q)))
      .sort((a, b) => a.name.localeCompare(b.name));
  }, [users.data, filter, query]);

  return (
    <Page title="Employees" intro="Everyone in your company and who they report to. Managers rate their direct reports."
          actions={(
            <>
              <Button variant="default" leftSection={<IconFileUpload size={16} />} onClick={() => setImporting(true)}>Import CSV</Button>
              <Button leftSection={<IconPlus size={16} />} onClick={() => setAdding(true)}>Add employee</Button>
            </>
          )}>
      <Group justify="space-between" wrap="wrap">
        <SegmentedControl value={filter} onChange={(v) => setFilter(v as Filter)} data={[
          { value: 'current', label: 'Current' }, { value: 'INVITED', label: 'Invited' },
          { value: 'DEACTIVATED', label: 'Deactivated' }, { value: 'all', label: 'All' },
        ]} />
        <TextInput placeholder="Search name, role, department" leftSection={<IconSearch size={16} />} w={280}
                   aria-label="Search employees" value={query} onChange={(e) => setQuery(e.currentTarget.value)} />
      </Group>
      <ErrorAlert error={users.error} />
      <TablePanel>
        <Table verticalSpacing="sm" horizontalSpacing="lg" highlightOnHover miw={760}>
          <Table.Thead>
            <Table.Tr>
              <Table.Th>Name</Table.Th>
              <Table.Th>Role</Table.Th>
              <Table.Th>Department</Table.Th>
              <Table.Th>Manager</Table.Th>
              <Table.Th>Status</Table.Th>
              <Table.Th ta="right">Reports</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {rows.map((u) => (
              <Table.Tr key={u.id}>
                <Table.Td>
                  <UnstyledButton onClick={() => setEditing(u)} aria-label={`Edit ${u.name}`} className={classes.person}>
                    <Text fw={600} size="sm">{u.name}{u.isAdmin && <Text span c="dimmed" fw={400}> · Admin</Text>}</Text>
                    <Text size="xs" c="dimmed">{u.email}</Text>
                  </UnstyledButton>
                </Table.Td>
                <Table.Td>{u.roleTitle ?? <Text span c="dimmed">—</Text>}</Table.Td>
                <Table.Td>{u.department ?? <Text span c="dimmed">—</Text>}</Table.Td>
                <Table.Td>{u.managerName ?? <Text span c="dimmed">—</Text>}</Table.Td>
                <Table.Td><StateBadge state={u.status} /></Table.Td>
                <Table.Td ta="right" className="k-num">{u.directReportCount}</Table.Td>
              </Table.Tr>
            ))}
          </Table.Tbody>
        </Table>
        {users.isSuccess && rows.length === 0 && (
          <Text c="dimmed" p="lg">
            {users.data.length === 0 ? 'No one here yet. Add people one by one or import a CSV.' : 'Nobody matches this filter.'}
          </Text>
        )}
      </TablePanel>
      <EmployeeForm opened={adding || editing !== null} editing={editing} everyone={users.data ?? []}
                    onClose={() => { setAdding(false); setEditing(null); }} />
      <CsvUpload<{ created: number }> title="Import employees" endpoint="/api/users/import" opened={importing}
                                      onClose={() => setImporting(false)} invalidate={[USERS_KEY]}
                                      describe={(r) => `${r.created} ${r.created === 1 ? 'person' : 'people'} added`}
                                      help={<>Columns: <b>name</b>, <b>email</b>, and optionally <b>role_title</b>, <b>department</b>, <b>manager_email</b>, <b>is_admin</b>. Everyone gets an invite email. If any row has a problem, nothing is imported.</>} />
    </Page>
  );
}
