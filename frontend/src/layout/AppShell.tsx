import { AppShell as Shell, Burger, Group, NavLink, ScrollArea, Stack, Text, UnstyledButton } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import {
  IconBuildingSkyscraper, IconChecklist, IconGavel, IconLogout, IconRosette, IconSettings, IconTargetArrow,
  IconUserCheck, IconUsers, IconUsersGroup,
} from '@tabler/icons-react';
import { Link, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { Wordmark } from '../auth/AuthLayout';
import { ThemeToggle } from '../components/ThemeToggle';
import classes from './AppShell.module.css';

interface Item {
  to: string;
  label: string;
  icon: typeof IconUsers;
}

const MEMBER: Item[] = [
  { to: '/reviews/mine', label: 'My reviews', icon: IconRosette },
  { to: '/team', label: 'My team', icon: IconUsersGroup },
  { to: '/approvals', label: 'Approvals', icon: IconUserCheck },
];

const ADMIN: Item[] = [
  { to: '/admin/employees', label: 'Employees', icon: IconUsers },
  { to: '/admin/templates', label: 'KPI templates', icon: IconTargetArrow },
  { to: '/admin/cycles', label: 'Review cycles', icon: IconChecklist },
  { to: '/admin/disputes', label: 'Disputes', icon: IconGavel },
  { to: '/admin/settings', label: 'Settings', icon: IconSettings },
];

const PLATFORM: Item[] = [{ to: '/platform', label: 'Companies', icon: IconBuildingSkyscraper }];

export function AppShell() {
  const { user, logout } = useAuth();
  const [opened, { toggle, close }] = useDisclosure(false);
  const { pathname } = useLocation();
  if (!user) return <Outlet />; // the role guard inside sends them to sign in

  const groups: { title?: string; items: Item[] }[] = user.isPlatform
    ? [{ items: PLATFORM }]
    : [{ items: MEMBER }, ...(user.isAdmin ? [{ title: 'Company admin', items: ADMIN }] : [])];

  return (
    <Shell header={{ height: 56, collapsed: false }} navbar={{ width: 248, breakpoint: 'sm', collapsed: { mobile: !opened } }}
           padding="xl" classNames={{ main: classes.main }}>
      <Shell.Header className={classes.header}>
        <Group h="100%" px="md" justify="space-between">
          <Group gap="sm">
            <Burger opened={opened} onClick={toggle} hiddenFrom="sm" size="sm" aria-label="Open menu" />
            <Wordmark />
          </Group>
          <ThemeToggle />
        </Group>
      </Shell.Header>
      <Shell.Navbar p="sm" className={classes.navbar}>
        <Shell.Section grow component={ScrollArea}>
          <nav aria-label="Main">
            <Stack gap="lg">
              {groups.map((g, gi) => (
                <Stack gap={2} key={gi}>
                  {g.title && <Text size="xs" c="dimmed" fw={600} px="sm" mb={4}>{g.title}</Text>}
                  {g.items.map((it) => (
                    <NavLink key={it.to} component={Link} to={it.to} label={it.label} onClick={close}
                             leftSection={<it.icon size={18} stroke={1.7} />}
                             active={pathname === it.to || pathname.startsWith(it.to + '/')}
                             className={classes.link} />
                  ))}
                </Stack>
              ))}
            </Stack>
          </nav>
        </Shell.Section>
        <Shell.Section className={classes.footer}>
          <Group justify="space-between" wrap="nowrap" px="xs" pt="sm">
            <Stack gap={0} style={{ minWidth: 0 }}>
              <Text size="sm" fw={600} truncate>{user.name}</Text>
              <Text size="xs" c="dimmed" truncate>{user.email}</Text>
            </Stack>
            <UnstyledButton onClick={() => logout()} className={classes.signOut} aria-label="Sign out" title="Sign out">
              <IconLogout size={18} stroke={1.7} />
            </UnstyledButton>
          </Group>
        </Shell.Section>
      </Shell.Navbar>
      <Shell.Main>
        <Outlet />
      </Shell.Main>
    </Shell>
  );
}
