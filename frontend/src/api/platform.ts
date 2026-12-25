export interface CompanySummary {
  id: string;
  name: string;
  status: 'ACTIVE' | 'SUSPENDED';
  userCount: number;
  createdAt: string;
}

export interface CreatedCompany {
  id: string;
  name: string;
  status: string;
  admin: { id: string; email: string; status: string };
}
