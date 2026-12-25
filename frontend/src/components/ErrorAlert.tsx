import { Alert, List } from '@mantine/core';
import { IconAlertCircle } from '@tabler/icons-react';
import { ApiError } from '../api/client';

/** Shows what went wrong in the API's own words; CSV row problems are listed one per line. */
export function ErrorAlert({ error, title }: { error: unknown; title?: string }) {
  if (!error) return null;
  const message = error instanceof Error ? error.message : 'Something went wrong. Try again.';
  const rows = error instanceof ApiError
    ? (error.details ?? []).filter((d): d is { row: number; message: string } =>
      typeof d === 'object' && d !== null && 'row' in d)
    : [];
  const notes = error instanceof ApiError ? (error.details ?? []).filter((d): d is string => typeof d === 'string') : [];
  return (
    <Alert color="red" variant="light" icon={<IconAlertCircle size={18} />} title={title} role="alert">
      {message}
      {notes.length > 0 && (
        <List size="sm" mt="xs" spacing={2}>
          {notes.map((n, i) => <List.Item key={i}>{n}</List.Item>)}
        </List>
      )}
      {rows.length > 0 && (
        <List size="sm" mt="xs" spacing={2}>
          {rows.map((r, i) => (
            <List.Item key={i}>Row {r.row}: {r.message}</List.Item>
          ))}
        </List>
      )}
    </Alert>
  );
}
