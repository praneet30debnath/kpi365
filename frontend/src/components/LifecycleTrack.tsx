import { Text } from '@mantine/core';
import type { ReviewState } from '../api/types';
import classes from './LifecycleTrack.module.css';

const STEPS: { label: string; states: ReviewState[] }[] = [
  { label: 'Draft', states: ['DRAFT'] },
  { label: 'In approval', states: ['IN_APPROVAL'] },
  { label: 'Rated', states: ['RATED'] },
  { label: 'Disputed', states: ['DISPUTED'] },
  { label: 'Final', states: ['FINAL'] },
];

/**
 * Where a review is in its life: Draft → In approval → Rated → Final, with Disputed shown only when it happens.
 * The progress line slides to the new step when the state changes.
 */
export function LifecycleTrack({ state, round }: { state: ReviewState; round: number }) {
  if (state === 'CANCELLED') {
    return <Text c="dimmed" size="sm" className={classes.cancelled}>Excluded from this cycle. Nothing more happens to this review.</Text>;
  }
  const steps = STEPS.filter((s) => s.label !== 'Disputed' || state === 'DISPUTED');
  const current = steps.findIndex((s) => s.states.includes(state));
  const progress = steps.length > 1 ? current / (steps.length - 1) : 0;
  return (
    <div className={classes.root}>
      <ol className={classes.track} style={{ ['--k-progress' as string]: progress }}>
        {steps.map((s, i) => (
          <li key={s.label} className={classes.step} data-done={i < current ? 'true' : undefined}
              data-current={i === current ? 'true' : undefined} data-branch={s.label === 'Disputed' ? 'true' : undefined}
              aria-current={i === current ? 'step' : undefined}>
            <span className={classes.dot} aria-hidden />
            <span className={classes.label}>{s.label}</span>
          </li>
        ))}
      </ol>
      {round > 1 && <Text size="xs" c="dimmed" mt={6}>Round {round}</Text>}
    </div>
  );
}
