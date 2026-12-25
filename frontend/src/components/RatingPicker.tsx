import { useRef, type KeyboardEvent } from 'react';
import { SCORE_COLORS, scoreInk } from '../theme';
import classes from './RatingPicker.module.css';

/**
 * Pick 1–5 (or yes/no). A radio group: arrow keys move, the chosen tile takes its score colour.
 */
export function RatingPicker({ label, value, onChange, options = [1, 2, 3, 4, 5], names }: {
  label: string;
  value: number | null | undefined;
  onChange: (v: number) => void;
  options?: number[];
  /** Text per option instead of the number (yes/no). */
  names?: Record<number, string>;
}) {
  const refs = useRef<(HTMLButtonElement | null)[]>([]);
  function key(e: KeyboardEvent, i: number) {
    const step = e.key === 'ArrowRight' || e.key === 'ArrowDown' ? 1 : e.key === 'ArrowLeft' || e.key === 'ArrowUp' ? -1 : 0;
    if (!step) return;
    e.preventDefault();
    const next = (i + step + options.length) % options.length;
    onChange(options[next]);
    refs.current[next]?.focus();
  }
  const focusable = value != null && options.includes(value) ? value : options[0];
  return (
    <div role="radiogroup" aria-label={label} className={classes.group}>
      {options.map((o, i) => {
        const checked = value === o;
        return (
          <button key={o} ref={(el) => { refs.current[i] = el; }} type="button" role="radio" aria-checked={checked}
                  tabIndex={o === focusable ? 0 : -1} className={classes.tile} data-checked={checked || undefined}
                  style={checked ? { ['--k-tile' as string]: SCORE_COLORS[o - 1], ['--k-tile-ink' as string]: scoreInk(o) } : undefined}
                  onClick={() => onChange(o)} onKeyDown={(e) => key(e, i)}>
            {names?.[o] ?? o}
          </button>
        );
      })}
    </div>
  );
}
