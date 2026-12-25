/** Mirrors of the API's JSON. Fields the server hides are simply absent, hence the many optionals. */

export interface UserView {
  id: string;
  name: string;
  email: string;
  companyId: string | null;
  isAdmin: boolean;
  isPlatform: boolean;
}

export interface SessionView {
  accessToken: string;
  user: UserView;
}

export type ReviewState = 'DRAFT' | 'IN_APPROVAL' | 'RATED' | 'DISPUTED' | 'FINAL' | 'CANCELLED';
