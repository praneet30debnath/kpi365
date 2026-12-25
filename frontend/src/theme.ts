import { createTheme, type MantineColorsTuple, type CSSVariablesResolver } from '@mantine/core';

/** Ultramarine, light to dark; index 6 is the light-scheme primary (#3A4BD6), 3 the dark-scheme one. */
const ultramarine: MantineColorsTuple = [
  '#eef0ff', '#dce0ff', '#b6bdfb', '#8c98ff', '#6a78f0', '#5262e6', '#3a4bd6', '#2f3ec0', '#2635a9', '#1b2a92',
];

/** Marigold: things waiting for you. */
const marigold: MantineColorsTuple = [
  '#fff8e6', '#ffefc4', '#fde08e', '#f9cd57', '#f6b93b', '#f0a915', '#e59a00', '#c78400', '#a86f00', '#8a5a00',
];

/** Navy-tinted greys for the dark scheme (index 7 = panel, 8 = line-ish, 9 = page). */
const night: MantineColorsTuple = [
  '#e6e9f2', '#c4cadb', '#9aa3bd', '#737d9a', '#525c7a', '#3a4462', '#28324d', '#161c30', '#121829', '#0f1424',
];

export const SCORE_COLORS = ['#D64545', '#E9813A', '#D9B21F', '#5FB35D', '#22916F'] as const;

/** Text colour that stays readable (WCAG AA) on a score colour: dark on the light yellow and green. */
export function scoreInk(score: number) {
  return score === 3 || score === 4 ? '#1B2440' : '#FFFFFF';
}

export const theme = createTheme({
  primaryColor: 'ultramarine',
  primaryShade: { light: 6, dark: 3 },
  colors: { ultramarine, marigold, dark: night },
  fontFamily: "'Instrument Sans', system-ui, sans-serif",
  fontFamilyMonospace: "ui-monospace, 'Cascadia Code', monospace",
  headings: {
    fontFamily: "'Bricolage Grotesque', 'Instrument Sans', system-ui, sans-serif",
    fontWeight: '650',
    sizes: {
      h1: { fontSize: '2rem', lineHeight: '1.2' },
      h2: { fontSize: '1.5rem', lineHeight: '1.25' },
      h3: { fontSize: '1.125rem', lineHeight: '1.35' },
    },
  },
  fontSizes: { xs: '0.8125rem', sm: '0.875rem', md: '0.9375rem', lg: '1.125rem', xl: '1.5rem' },
  lineHeights: { md: '1.55' },
  defaultRadius: 'md',
  radius: { sm: '6px', md: '8px', lg: '12px', xl: '20px' },
  focusRing: 'auto',
  cursorType: 'pointer',
  components: {
    Paper: { defaultProps: { radius: 'lg' } },
    Badge: { defaultProps: { radius: 'xl' } },
    Modal: { defaultProps: { radius: 'lg', transitionProps: { transition: 'pop', duration: 180 } } },
    Drawer: { defaultProps: { transitionProps: { transition: 'slide-left', duration: 200 } } },
  },
});

/** Page, panel, line and ink tokens per scheme, read by styles.css and components as var(--k-*). */
export const resolver: CSSVariablesResolver = () => ({
  variables: {},
  light: {
    '--k-ink': '#1B2440',
    '--k-ink-soft': '#5A6482',
    '--k-surface': '#F7F8FB',
    '--k-panel': '#FFFFFF',
    '--k-line': '#E2E6EF',
    '--k-marigold': '#E59A00',
    '--mantine-color-body': '#F7F8FB',
    '--mantine-color-text': '#1B2440',
  },
  dark: {
    '--k-ink': '#E6E9F2',
    '--k-ink-soft': '#9AA3BD',
    '--k-surface': '#0F1424',
    '--k-panel': '#161C30',
    '--k-line': '#28324D',
    '--k-marigold': '#F6B93B',
    '--mantine-color-body': '#0F1424',
    '--mantine-color-text': '#E6E9F2',
  },
});
