export interface ViewAlert {
  kind: 'success' | 'error' | 'info';
  message: string;
  code?: number;
  requestId?: string;
}
