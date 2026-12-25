import { useEffect, useState, type FormEvent } from 'react';
import { Button, CopyButton, Divider, Drawer, Group, Select, Stack, Switch, Text, TextInput } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { api, useAction } from '../api/hooks';
import { USERS_KEY, type Employee } from '../api/users';
import { ConfirmButton } from '../components/ConfirmButton';
import { ErrorAlert } from '../components/ErrorAlert';
import { StateBadge } from '../components/StateBadge';
import { useAuth } from '../auth/AuthContext';

interface Fields {
  name: string;
  email: string;
  roleTitle: string;
  department: string;
  managerId: string | null;
  isAdmin: boolean;
}

const EMPTY: Fields = { name: '', email: '', roleTitle: '', department: '', managerId: null, isAdmin: false };
const blankToNull = (s: string) => (s.trim() ? s.trim() : null);

/** Add a person (an invite email goes out) or edit one. {@code editing} null + opened means "add". */
export function EmployeeForm({ opened, editing, everyone, onClose }: {
  opened: boolean;
  editing: Employee | null;
  everyone: Employee[];
  onClose: () => void;
}) {
  const { user } = useAuth();
  const [f, setF] = useState<Fields>(EMPTY);
  useEffect(() => {
    setF(editing ? {
      name: editing.name, email: editing.email, roleTitle: editing.roleTitle ?? '', department: editing.department ?? '',
      managerId: editing.managerId, isAdmin: editing.isAdmin,
    } : EMPTY);
  }, [editing, opened]);

  const save = useAction(
    (v: Fields) => {
      const common = { roleTitle: blankToNull(v.roleTitle), department: blankToNull(v.department), managerId: v.managerId, isAdmin: v.isAdmin };
      // the list reloads after a conflict; use the newest version of this person, not the one the form opened with
      const version = everyone.find((e) => e.id === editing?.id)?.version ?? editing?.version;
      return editing
        ? api<Employee>(`/api/users/${editing.id}`, { method: 'PATCH', body: { version, name: v.name.trim(), ...common } })
        : api<Employee>('/api/users', { method: 'POST', body: { name: v.name.trim(), email: v.email.trim(), ...common } });
    },
    { invalidate: [USERS_KEY], success: editing ? 'Saved' : (u: Employee) => `Invite sent to ${u.email}` },
  );
  const deactivate = useAction((e: Employee) => api(`/api/users/${e.id}/deactivate`, { method: 'POST' }),
    { invalidate: [USERS_KEY] });
  const resend = useAction((e: Employee) => api(`/api/users/${e.id}/resend-invite`, { method: 'POST' }),
    { success: 'Invite sent again' });

  const managers = everyone
    .filter((e) => e.status !== 'DEACTIVATED' && e.id !== editing?.id)
    .map((e) => ({ value: e.id, label: e.name }));

  function submit(e: FormEvent) {
    e.preventDefault();
    save.mutate(f, { onSuccess: () => onClose() });
  }

  const ready = f.name.trim() && (editing || f.email.includes('@'));
  return (
    <Drawer opened={opened} onClose={onClose} position="right" size="md"
            title={editing ? editing.name : 'Add employee'}>
      <form onSubmit={submit}>
        <Stack>
          {editing && <Group gap="xs"><StateBadge state={editing.status} />{editing.isAdmin && <Text size="sm" c="dimmed">Admin</Text>}</Group>}
          <ErrorAlert error={save.error ?? deactivate.error ?? resend.error} />
          <TextInput label="Name" required value={f.name} onChange={(e) => setF({ ...f, name: e.currentTarget.value })} />
          <TextInput label="Email" type="email" required={!editing} disabled={!!editing} value={f.email}
                     description={editing ? undefined : 'They get an email to set their password.'}
                     onChange={(e) => setF({ ...f, email: e.currentTarget.value })} />
          <TextInput label="Role title" value={f.roleTitle} description="Used to pick their KPI template"
                     onChange={(e) => setF({ ...f, roleTitle: e.currentTarget.value })} />
          <TextInput label="Department" value={f.department}
                     onChange={(e) => setF({ ...f, department: e.currentTarget.value })} />
          <Select label="Manager" placeholder="No manager" data={managers} value={f.managerId} clearable searchable
                  description="The manager rates them; the managers above approve."
                  onChange={(v) => setF({ ...f, managerId: v })} />
          <Switch label="Company Admin" description="Can manage people, templates, cycles and disputes"
                  checked={f.isAdmin} onChange={(e) => setF({ ...f, isAdmin: e.currentTarget.checked })} />
          <Group justify="flex-end">
            <Button variant="default" onClick={onClose}>Cancel</Button>
            <Button type="submit" loading={save.isPending} disabled={!ready}>
              {editing ? 'Save changes' : 'Add and send invite'}
            </Button>
          </Group>
          {editing && editing.id !== user?.id && editing.status !== 'DEACTIVATED' && (
            <>
              <Divider my="sm" />
              <Group gap="xs">
                <Text size="xs" c="dimmed">User id {editing.id}</Text>
                <CopyButton value={editing.id}>
                  {({ copied, copy }) => <Button size="compact-xs" variant="subtle" onClick={copy}>{copied ? 'Copied' : 'Copy'}</Button>}
                </CopyButton>
              </Group>
              <Group justify="space-between">
                {editing.status === 'INVITED' ? (
                  <Button variant="subtle" loading={resend.isPending} onClick={() => resend.mutate(editing)}>Send invite again</Button>
                ) : <span />}
                <ConfirmButton variant="subtle" color="red" disabled={deactivate.isPending}
                               question={`Deactivate ${editing.name}?`} confirmLabel="Deactivate"
                               explanation="They can no longer sign in. Their review in the open cycle is cancelled, and any approval waiting on them moves to the next manager up."
                               onConfirm={() => deactivate.mutate(editing, {
                                 onSuccess: () => {
                                   notifications.show({ color: 'teal', message: `${editing.name} was deactivated` });
                                   onClose();
                                 },
                               })}>
                  Deactivate
                </ConfirmButton>
              </Group>
            </>
          )}
        </Stack>
      </form>
    </Drawer>
  );
}
