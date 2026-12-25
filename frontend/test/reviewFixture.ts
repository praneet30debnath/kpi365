/** A review as GET /api/reviews/{id} returns it; override per test. */
export function reviewView(over: Record<string, unknown> = {}) {
  return {
    id: 'r1', cycleId: 'cy1', cycleName: 'Q1 2027', cycleStatus: 'OPEN',
    employee: { id: 'u-emp', name: 'Asha Rao' }, rater: { id: 'u-mgr', name: 'Ravi Kumar' }, templateId: 't1',
    state: 'DRAFT', round: 1, rowVersion: 3, challengeUsed: false,
    items: [
      { fieldId: 'f1', name: 'Teamwork', type: 'RATING_1_5', weight: 60 },
      { fieldId: 'f2', name: 'Revenue', type: 'NUMERIC', unit: 'INR', weight: 40, direction: 'HIGHER_BETTER', target: 1000000 },
    ],
    viewerRoles: ['RATER'],
    ...over,
  };
}

export const raterUser = { id: 'u-mgr', name: 'Ravi Kumar', email: 'ravi@acme.com', companyId: 'c1', isAdmin: false, isPlatform: false };
export const employeeUser = { id: 'u-emp', name: 'Asha Rao', email: 'asha@acme.com', companyId: 'c1', isAdmin: false, isPlatform: false };
export const bossUser = { id: 'u-boss', name: 'Sunita Menon', email: 'sunita@acme.com', companyId: 'c1', isAdmin: false, isPlatform: false };
export const adminUser = { id: 'u-hr', name: 'Meera Iyer', email: 'meera@acme.com', companyId: 'c1', isAdmin: true, isPlatform: false };
