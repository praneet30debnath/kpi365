import { useId, useState, type ReactNode } from 'react';
import { Button, Group, Input, Modal, Stack, Text } from '@mantine/core';
import { IconFileSpreadsheet } from '@tabler/icons-react';
import { api, useAction } from '../api/hooks';
import type { QueryKey } from '@tanstack/react-query';
import { ErrorAlert } from './ErrorAlert';
import classes from './CsvUpload.module.css';

interface Props<R> {
  title: string;
  endpoint: string;
  opened: boolean;
  onClose: () => void;
  /** Which columns the file needs, in plain words. */
  help: ReactNode;
  /** The success line, e.g. "12 people added". */
  describe: (result: R) => string;
  invalidate?: QueryKey[];
  /** Extra fields shown above the file picker (e.g. a reason). */
  extra?: ReactNode;
  canUpload?: boolean;
}

/** Upload a CSV; the server checks every row first, so either everything is saved or the problems are listed. */
export function CsvUpload<R>({ title, endpoint, opened, onClose, help, describe, invalidate, extra, canUpload = true }: Props<R>) {
  const id = useId();
  const [file, setFile] = useState<File | null>(null);
  const [done, setDone] = useState<string | null>(null);
  const upload = useAction(
    (f: File) => api<R>(endpoint, { method: 'POST', raw: f, contentType: 'text/csv' }),
    { invalidate },
  );

  function close() {
    setFile(null);
    setDone(null);
    upload.reset();
    onClose();
  }

  return (
    <Modal opened={opened} onClose={close} title={title} centered size="lg">
      <Stack>
        <Text size="sm">{help}</Text>
        {extra}
        <Input.Wrapper label="CSV file" id={id}>
          <input id={id} type="file" accept=".csv,text/csv" className={classes.file}
                 onChange={(e) => { setFile(e.currentTarget.files?.[0] ?? null); setDone(null); upload.reset(); }} />
        </Input.Wrapper>
        {done && (
          <Group gap="xs" c="teal">
            <IconFileSpreadsheet size={18} />
            <Text fw={600}>{done}</Text>
          </Group>
        )}
        <ErrorAlert error={upload.error} />
        <Group justify="flex-end">
          <Button variant="default" onClick={close}>{done ? 'Done' : 'Cancel'}</Button>
          <Button disabled={!file || !canUpload} loading={upload.isPending}
                  onClick={() => file && upload.mutate(file, { onSuccess: (r) => setDone(describe(r)) })}>
            Upload
          </Button>
        </Group>
      </Stack>
    </Modal>
  );
}
