import { Badge, Group, Paper, SimpleGrid, Stack, Text } from '@mantine/core';
import { Link } from 'react-router-dom';
import { useApi } from '../api/hooks';
import { REVIEWS_KEY, type ReviewSummary } from '../api/reviews';
import { Page } from '../layout/Page';
import { StateBadge } from '../components/StateBadge';
import { ScoreMeter } from '../components/ScoreMeter';
import { ErrorAlert } from '../components/ErrorAlert';
import classes from './Lists.module.css';

const SHOWN = ['RATED', 'DISPUTED', 'FINAL'];

export function MyReviewsPage() {
  const q = useApi<ReviewSummary[]>([...REVIEWS_KEY, 'mine'], '/api/reviews/mine');
  return (
    <Page title="My reviews" intro="Your targets and ratings, one card per cycle. Ratings appear here once they are approved.">
      <ErrorAlert error={q.error} />
      {q.isSuccess && q.data.length === 0 && (
        <Paper className="k-panel" p="xl"><Text c="dimmed">No reviews yet. When HR opens a review cycle, yours appears here with your targets.</Text></Paper>
      )}
      <SimpleGrid cols={{ base: 1, sm: 2, lg: 3 }}>
        {(q.data ?? []).map((r) => (
          <Paper key={r.id} component={Link} to={`/reviews/${r.id}`} className={`k-panel ${classes.card}`} p="lg">
            <Stack gap="md">
              <Group justify="space-between" wrap="nowrap">
                <Text ff="heading" fw={650} size="lg">{r.cycleName}</Text>
                <StateBadge state={r.state} />
              </Group>
              {SHOWN.includes(r.state) && r.finalScore != null
                ? <ScoreMeter score={Number(r.finalScore)} size="lg" />
                : <ScoreMeter score={null} hiddenReason={r.state === 'CANCELLED' ? 'unscored' : 'hidden'} />}
              {r.state === 'RATED' && <Badge color="marigold" variant="light" tt="none" w="fit-content">Accept or challenge</Badge>}
              {r.rater && <Text size="sm" c="dimmed">Rated by {r.rater.name}</Text>}
            </Stack>
          </Paper>
        ))}
      </SimpleGrid>
    </Page>
  );
}
