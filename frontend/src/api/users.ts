export type UserStatus = 'INVITED' | 'ACTIVE' | 'DEACTIVATED';

export interface Employee {
  id: string;
  name: string;
  email: string;
  isAdmin: boolean;
  managerId: string | null;
  managerName: string | null;
  roleTitle: string | null;
  department: string | null;
  status: UserStatus;
  directReportCount: number;
  version: number;
}

export const USERS_KEY = ['users'];
