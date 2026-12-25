import type { ReactNode } from 'react';
import { Box, Group, Stack, Text, Title } from '@mantine/core';
import classes from './AuthLayout.module.css';
import { ThemeToggle } from '../components/ThemeToggle';

const STEPS = ['Targets set', 'Rated', 'Approved', 'Final'];

/** Sign-in and password pages: a quiet form beside a panel that shows what the product is for. */
export function AuthLayout({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className={classes.root}>
      <aside className={classes.brand} aria-hidden>
        <Wordmark light />
        <Box>
          <Title order={2} className={classes.statement}>
            Every review, from target to final score, where everyone can follow it.
          </Title>
          <ol className={classes.track}>
            {STEPS.map((s) => (
              <li key={s}>{s}</li>
            ))}
          </ol>
        </Box>
        <Text size="xs" c="rgba(255,255,255,0.55)">KPI365</Text>
      </aside>
      <main className={classes.form}>
        <Group justify="space-between" w="100%" maw={380} className={classes.top}>
          <span className={classes.mobileMark}><Wordmark /></span>
          <ThemeToggle />
        </Group>
        <Stack w="100%" maw={380} gap="lg" my="auto">
          <Title order={1}>{title}</Title>
          {children}
        </Stack>
      </main>
    </div>
  );
}

export function Wordmark({ light }: { light?: boolean }) {
  return (
    <Group gap={8} wrap="nowrap">
      <svg width="26" height="26" viewBox="0 0 32 32" aria-hidden>
        <rect width="32" height="32" rx="8" fill={light ? 'rgba(255,255,255,0.12)' : '#3A4BD6'} />
        <g fill="#fff">
          <rect x="6" y="20" width="3.5" height="6" rx="1" />
          <rect x="11" y="16" width="3.5" height="10" rx="1" />
          <rect x="16" y="12" width="3.5" height="14" rx="1" />
          <rect x="21" y="8" width="3.5" height="18" rx="1" fill="#F6B93B" />
        </g>
      </svg>
      <Text ff="heading" fw={700} size="lg" c={light ? 'white' : undefined}>KPI365</Text>
    </Group>
  );
}
