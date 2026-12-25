import { useEffect, useState } from 'react';
import { Group, Text } from '@mantine/core';
import { SCORE_COLORS } from '../theme';
import classes from './ScoreMeter.module.css';

export interface ScoreMeterProps {
  /** 1–5, possibly fractional (final scores). Absent when the server hides it or nothing is scored yet. */
  score: number | null | undefined;
  size?: 'sm' | 'lg';
  /** What to say when there is no score. */
  hiddenReason?: 'hidden' | 'unscored';
}

function format(score: number) {
  return Number.isInteger(score) ? String(score) : score.toFixed(1).replace(/\.0$/, '');
}

/**
 * Five segments filled up to the score, coloured by the score, with the number beside it. On first show (or when
 * the score changes) the segments fill one after another.
 */
export function ScoreMeter({ score, size = 'sm', hiddenReason = 'unscored' }: ScoreMeterProps) {
  const [shown, setShown] = useState(0);
  useEffect(() => {
    if (score == null) return;
    const id = requestAnimationFrame(() => setShown(score));
    return () => cancelAnimationFrame(id);
  }, [score]);

  if (score == null) {
    return (
      <Text size="sm" c="dimmed" fs="italic">
        {hiddenReason === 'hidden' ? 'Hidden until approved' : 'Not scored yet'}
      </Text>
    );
  }
  const color = SCORE_COLORS[Math.min(5, Math.max(1, Math.round(score))) - 1];
  return (
    <Group gap={size === 'lg' ? 12 : 8} wrap="nowrap" role="img" aria-label={`Score ${format(score)} out of 5`}
           className={classes.root} data-size={size}>
      <div className={classes.segments} aria-hidden>
        {[0, 1, 2, 3, 4].map((i) => {
          const target = Math.round(Math.min(1, Math.max(0, score - i)) * 100);
          const now = Math.round(Math.min(1, Math.max(0, shown - i)) * 100);
          return (
            <span key={i} className={classes.segment} data-fill={target}>
              <span className={classes.fill}
                    style={{ width: `${now}%`, background: color, transitionDelay: `${i * 70}ms` }} />
            </span>
          );
        })}
      </div>
      <Text component="span" ff="heading" fw={700} className={`${classes.value} k-num`} aria-hidden>
        {format(score)}
      </Text>
    </Group>
  );
}
