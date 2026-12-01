import type { AppSession } from '../../structs/AppSession.ts';

export class SessionStorageBusiness {
  private session: AppSession | null = null;

  save(session: AppSession): void {
    this.session = session;
  }

  read(): AppSession | null {
    return this.session;
  }

  clear(): void {
    this.session = null;
  }
}
