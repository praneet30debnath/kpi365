export type FieldType = 'RATING_1_5' | 'YES_NO' | 'NUMERIC';
export type Unit = 'INR' | 'PERCENT' | 'COUNT' | 'HOURS' | 'CUSTOM';
export type Direction = 'HIGHER_BETTER' | 'LOWER_BETTER';
export type TemplateStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';

export interface Bands {
  min5: number;
  min4: number;
  min3: number;
  min2: number;
}

export interface FieldView {
  id: string;
  position: number;
  name: string;
  description: string | null;
  type: FieldType;
  unit: Unit | null;
  unitLabel: string | null;
  weight: number;
  direction: Direction | null;
  bands: Bands | null;
}

export interface TemplateView {
  id: string;
  familyId: string;
  versionNo: number;
  name: string;
  roleTitle: string | null;
  department: string | null;
  status: TemplateStatus;
  publishedAt: string | null;
  rowVersion: number;
  weightTotal: number;
  fields: FieldView[] | null;
}

export interface CoverageRow {
  userId: string;
  name: string;
  roleTitle: string | null;
  department: string | null;
  templateId: string | null;
  templateName: string | null;
}

export interface PreviewResult {
  fields: { fieldId: string; name: string; achievementPercent: number | null; score: number }[];
  finalScore: number;
}

export const DEFAULT_BANDS: Bands = { min5: 100, min4: 90, min3: 75, min2: 50 };

export const TYPE_LABEL: Record<FieldType, string> = {
  RATING_1_5: 'Rating 1–5',
  YES_NO: 'Yes / no',
  NUMERIC: 'Number against a target',
};

export const UNIT_LABEL: Record<Unit, string> = {
  INR: 'Rupees (₹)',
  PERCENT: 'Percent (%)',
  COUNT: 'Count',
  HOURS: 'Hours',
  CUSTOM: 'Custom…',
};

/** "Sales · West", "Sales", "West department", or the company-wide default. */
export function appliesTo(t: { roleTitle: string | null; department: string | null }) {
  if (t.roleTitle && t.department) return `${t.roleTitle}, ${t.department}`;
  if (t.roleTitle) return t.roleTitle;
  if (t.department) return `${t.department} department`;
  return 'Everyone without a more specific template';
}

export function formatUnit(f: { unit: Unit | null; unitLabel: string | null }, value: number | string) {
  switch (f.unit) {
    case 'INR': return `₹${Number(value).toLocaleString('en-IN')}`;
    case 'PERCENT': return `${value}%`;
    case 'HOURS': return `${value} h`;
    case 'CUSTOM': return `${value} ${f.unitLabel ?? ''}`.trim();
    default: return String(value);
  }
}
