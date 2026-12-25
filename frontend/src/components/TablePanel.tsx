import type { ReactNode } from 'react';
import { Paper } from '@mantine/core';

/**
 * The panel every table sits in. On narrow screens the table scrolls sideways inside the panel instead of
 * spilling past its rounded edge.
 */
export function TablePanel({ children }: { children: ReactNode }) {
  return (
    <Paper className="k-panel" p={0} data-table-panel style={{ overflowX: 'auto' }}>
      {children}
    </Paper>
  );
}
