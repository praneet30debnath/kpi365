import { useRef, useState, type ReactNode } from 'react';
import { Button, Group, Modal, Text, type ButtonProps } from '@mantine/core';

interface Props extends ButtonProps {
  /** What the dialog asks, e.g. "Suspend Acme?" */
  question: string;
  /** What happens, in one or two plain sentences. */
  explanation?: ReactNode;
  /** The button in the dialog, named after the action. */
  confirmLabel: string;
  onConfirm: () => unknown;
  'aria-label'?: string;
  children: ReactNode;
}

/** A button that asks once before doing something hard to undo. */
export function ConfirmButton({ question, explanation, confirmLabel, onConfirm, children, color, ...rest }: Props) {
  const [open, setOpen] = useState(false);
  // the dialog stays clickable while it fades out; one confirmation per opening
  const fired = useRef(false);
  async function confirm() {
    if (fired.current) return;
    fired.current = true;
    setOpen(false);
    await onConfirm();
  }
  return (
    <>
      <Button color={color} {...rest} onClick={() => { fired.current = false; setOpen(true); }}>{children}</Button>
      <Modal opened={open} onClose={() => setOpen(false)} title={question} centered>
        {explanation && <Text size="sm" mb="lg">{explanation}</Text>}
        <Group justify="flex-end">
          <Button variant="default" onClick={() => setOpen(false)}>Cancel</Button>
          <Button color={color ?? 'red'} onClick={confirm}>{confirmLabel}</Button>
        </Group>
      </Modal>
    </>
  );
}
