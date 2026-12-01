import type { BackOfficeSession } from '../../structs/BackOfficeSession.ts';

export class SessionStorageBusiness {
  private workspaceSession: BackOfficeSession | null = null;
  private consoleSession: BackOfficeSession | null = null;

  saveWorkspace(session: BackOfficeSession): void {
    this.workspaceSession = session;
  }

  readWorkspace(): BackOfficeSession | null {
    return this.workspaceSession;
  }

  clearWorkspace(): void {
    this.workspaceSession = null;
  }

  saveConsole(session: BackOfficeSession): void {
    this.consoleSession = session;
  }

  readConsole(): BackOfficeSession | null {
    return this.consoleSession;
  }

  clearConsole(): void {
    this.consoleSession = null;
  }

  clearAll(): void {
    this.workspaceSession = null;
    this.consoleSession = null;
  }
}
