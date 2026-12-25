import { Divider, Stack } from '@mantine/core';
import { REVIEWS_KEY, type ReviewView } from '../api/reviews';
import { ApprovalsSection } from './ApprovalsSection';
import { OutcomeSection } from './OutcomeSection';

/** Everything after the rater submits: the approval chain, the employee's response, disputes, reopen. */
export function ReviewActions({ review }: { review: ReviewView }) {
  const key = [...REVIEWS_KEY, review.id];
  const showChain = (review.approvals ?? []).length > 0;
  return (
    <Stack gap="md">
      {showChain && <Divider />}
      <ApprovalsSection review={review} reviewKey={key} />
      <OutcomeSection review={review} reviewKey={key} />
    </Stack>
  );
}
