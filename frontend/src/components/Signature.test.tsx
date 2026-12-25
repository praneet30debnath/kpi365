import { screen } from '@testing-library/react';
import { renderWithProviders } from '../../test/render';
import { ScoreMeter } from './ScoreMeter';
import { LifecycleTrack } from './LifecycleTrack';

test('scoreMeter_partialSegment_andAriaLabel', () => {
  renderWithProviders(<ScoreMeter score={3.6} />);
  const meter = screen.getByRole('img', { name: 'Score 3.6 out of 5' });
  const fills = Array.from(meter.querySelectorAll('[data-fill]')).map((s) => s.getAttribute('data-fill'));
  expect(fills).toEqual(['100', '100', '100', '60', '0']);
  expect(screen.getByText('3.6')).toBeInTheDocument();
});

test('scoreMeter_wholeScore_showsInteger', () => {
  renderWithProviders(<ScoreMeter score={4} />);
  expect(screen.getByRole('img', { name: 'Score 4 out of 5' })).toBeInTheDocument();
  expect(screen.getByText('4')).toBeInTheDocument();
});

test('scoreMeter_null_showsHiddenText', () => {
  renderWithProviders(<ScoreMeter score={null} hiddenReason="hidden" />);
  expect(screen.getByText('Hidden until approved')).toBeInTheDocument();
  renderWithProviders(<ScoreMeter score={undefined} hiddenReason="unscored" />);
  expect(screen.getByText('Not scored yet')).toBeInTheDocument();
});

test('lifecycleTrack_marksCurrentStep', () => {
  renderWithProviders(<LifecycleTrack state="IN_APPROVAL" round={1} />);
  expect(screen.getByText('In approval').closest('li')).toHaveAttribute('aria-current', 'step');
  expect(screen.getByText('Draft').closest('li')).toHaveAttribute('data-done', 'true');
  expect(screen.getByText('Final').closest('li')).not.toHaveAttribute('aria-current');
});

test('lifecycleTrack_disputedBranch', () => {
  renderWithProviders(<LifecycleTrack state="DISPUTED" round={2} />);
  expect(screen.getByText('Disputed').closest('li')).toHaveAttribute('aria-current', 'step');
  expect(screen.getByText('Round 2')).toBeInTheDocument();
});

test('lifecycleTrack_cancelled_showsExcluded', () => {
  renderWithProviders(<LifecycleTrack state="CANCELLED" round={1} />);
  expect(screen.getByText(/Excluded from this cycle/)).toBeInTheDocument();
});
