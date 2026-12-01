import { useEffect, useState } from 'react';
import {
  resolveMessage,
  type BackOfficeReservation,
  type CatalogResource,
  type ResourceType,
  type UserManagement,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../business/B.ts';
import type { BackOfficeSession } from '../../../business/structs/BackOfficeSession.ts';
import { AssistedBookingView } from './console/AssistedBookingView.tsx';
import { AuditLogExplorerView } from './console/AuditLogExplorerView.tsx';
import { ConsoleLoginView } from './console/ConsoleLoginView.tsx';
import { ResourceCatalogView } from './console/ResourceCatalogView.tsx';
import { ScheduleExceptionView } from './console/ScheduleExceptionView.tsx';
import { UserManagementView } from './console/UserManagementView.tsx';
import { ProfessionalAgendaView } from './workspace/ProfessionalAgendaView.tsx';
import { WorkspaceLoginView } from './workspace/WorkspaceLoginView.tsx';

type PortalMode = 'workspace' | 'console';
type ConsoleTab = 'users' | 'catalog' | 'schedules' | 'assisted' | 'audit';

function detectInitialMode(): PortalMode {
  if (typeof window !== 'undefined') {
    const mode = new URLSearchParams(window.location.search).get('mode');
    if (mode === 'workspace') return 'workspace';
  }
  return 'console';
}

export function BackOfficeShellView() {
  const [mode, setMode] = useState<PortalMode>(() => detectInitialMode());
  const [workspaceSession, setWorkspaceSession] = useState<BackOfficeSession | null>(() =>
    B.workspaceAgenda.getCurrentSession()
  );
  const [consoleSession, setConsoleSession] = useState<BackOfficeSession | null>(() =>
    B.consoleAuth.getCurrentSession()
  );

  const [consoleTab, setConsoleTab] = useState<ConsoleTab>('users');
  const [users, setUsers] = useState<UserManagement[]>([]);
  const [resourceTypes, setResourceTypes] = useState<ResourceType[]>([]);
  const [resources, setResources] = useState<CatalogResource[]>([]);
  const [reservations, setReservations] = useState<BackOfficeReservation[]>([]);

  const tenantHostLabel =
    typeof window !== 'undefined' && window.location.host
      ? window.location.host
      : 'organizacion.resourcehub.app';

  async function refreshConsoleData(session: BackOfficeSession): Promise<void> {
    try {
      const [usersPage, typesList, resPage, bookingPage] = await Promise.all([
        B.consoleCatalog.listUsers(session.accessToken, 1, 50),
        B.consoleCatalog.listResourceTypes(session.accessToken),
        B.consoleCatalog.listResources(session.accessToken, 1, 50),
        B.consoleBooking.listHydratedReservations(session.accessToken, undefined, 1, 50),
      ]);
      setUsers(usersPage.items);
      setResourceTypes(typesList);
      setResources(resPage.items);
      setReservations(bookingPage.items);
    } catch {
      // Handled within individual views
    }
  }

  useEffect(() => {
    if (consoleSession && mode === 'console') {
      void refreshConsoleData(consoleSession);
    }
  }, [consoleSession?.accessToken, mode]);

  async function handleWorkspaceLogout(): Promise<void> {
    await B.workspaceAgenda.logout();
    setWorkspaceSession(null);
  }

  async function handleConsoleLogout(): Promise<void> {
    await B.consoleAuth.logout();
    setConsoleSession(null);
    setUsers([]);
    setResources([]);
    setReservations([]);
  }

  const personTypeIds = new Set(resourceTypes.filter((t) => t.nature === 'PERSON').map((t) => t.id));
  const personResources = resources.filter((r) => personTypeIds.has(r.resourceTypeId));

  return (
    <div className="app-frame">
      <header className="topbar">
        <div className="topbar-inner">
          <div>
            <span className="brand-mark">ResourceHub · BackOffice XF</span>
            <h1 className="site-title">{resolveMessage('backoffice.title')}</h1>
          </div>

          <div className="topbar-meta">
            <span className="host-badge" data-testid="bo-tenant-host-badge">
              {tenantHostLabel}
            </span>

            {!workspaceSession && !consoleSession ? (
              <div className="mode-switcher" role="group" aria-label="Selector de ámbito BackOffice">
                <button
                  type="button"
                  className={mode === 'workspace' ? 'nav-tab is-active' : 'nav-tab'}
                  onClick={() => setMode('workspace')}
                  data-testid="switch-mode-workspace"
                >
                  Vista Profesional (AMB-02)
                </button>
                <button
                  type="button"
                  className={mode === 'console' ? 'nav-tab is-active' : 'nav-tab'}
                  onClick={() => setMode('console')}
                  data-testid="switch-mode-console"
                >
                  Consola Gestión (AMB-03)
                </button>
              </div>
            ) : null}

            {mode === 'workspace' && workspaceSession ? (
              <button
                type="button"
                className="btn-secondary"
                onClick={() => void handleWorkspaceLogout()}
                data-testid="ws-logout-btn"
              >
                {resolveMessage('backoffice.nav.logout')}
              </button>
            ) : null}

            {mode === 'console' && consoleSession ? (
              <button
                type="button"
                className="btn-secondary"
                onClick={() => void handleConsoleLogout()}
                data-testid="console-logout-btn"
              >
                {resolveMessage('backoffice.nav.logout')}
              </button>
            ) : null}
          </div>
        </div>

        {mode === 'console' && consoleSession ? (
          <nav className="primary-nav" aria-label="Navegación Consola de Gestión">
            <button
              type="button"
              className={consoleTab === 'users' ? 'nav-tab is-active' : 'nav-tab'}
              onClick={() => setConsoleTab('users')}
              data-testid="tab-console-users"
            >
              {resolveMessage('backoffice.nav.users')}
            </button>
            <button
              type="button"
              className={consoleTab === 'catalog' ? 'nav-tab is-active' : 'nav-tab'}
              onClick={() => setConsoleTab('catalog')}
              data-testid="tab-console-catalog"
            >
              {resolveMessage('backoffice.nav.catalog')}
            </button>
            <button
              type="button"
              className={consoleTab === 'schedules' ? 'nav-tab is-active' : 'nav-tab'}
              onClick={() => setConsoleTab('schedules')}
              data-testid="tab-console-schedules"
            >
              {resolveMessage('backoffice.nav.schedules')}
            </button>
            <button
              type="button"
              className={consoleTab === 'assisted' ? 'nav-tab is-active' : 'nav-tab'}
              onClick={() => setConsoleTab('assisted')}
              data-testid="tab-console-assisted"
            >
              {resolveMessage('backoffice.nav.assisted')}
            </button>
            <button
              type="button"
              className={consoleTab === 'audit' ? 'nav-tab is-active' : 'nav-tab'}
              onClick={() => setConsoleTab('audit')}
              data-testid="tab-console-audit"
            >
              {resolveMessage('backoffice.nav.audit')}
            </button>
          </nav>
        ) : null}
      </header>

      <main className="main-container">
        {mode === 'workspace' ? (
          !workspaceSession ? (
            <WorkspaceLoginView
              tenantHostLabel={tenantHostLabel}
              onAuthenticated={setWorkspaceSession}
            />
          ) : (
            <ProfessionalAgendaView accessToken={workspaceSession.accessToken} />
          )
        ) : !consoleSession ? (
          <ConsoleLoginView
            tenantHostLabel={tenantHostLabel}
            onAuthenticated={setConsoleSession}
          />
        ) : consoleTab === 'users' ? (
          <UserManagementView
            accessToken={consoleSession.accessToken}
            actorRole={consoleSession.role}
            users={users}
            personResources={personResources}
            onRefresh={() => refreshConsoleData(consoleSession)}
          />
        ) : consoleTab === 'catalog' ? (
          <ResourceCatalogView
            accessToken={consoleSession.accessToken}
            resourceTypes={resourceTypes}
            resources={resources}
            onRefresh={() => refreshConsoleData(consoleSession)}
          />
        ) : consoleTab === 'schedules' ? (
          <ScheduleExceptionView
            accessToken={consoleSession.accessToken}
            resources={resources}
          />
        ) : consoleTab === 'assisted' ? (
          <AssistedBookingView
            accessToken={consoleSession.accessToken}
            users={users}
            resources={resources}
            reservations={reservations}
            onRefresh={() => refreshConsoleData(consoleSession)}
          />
        ) : (
          <AuditLogExplorerView accessToken={consoleSession.accessToken} />
        )}
      </main>
    </div>
  );
}
