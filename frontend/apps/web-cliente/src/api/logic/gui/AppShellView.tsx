import { useEffect, useState } from 'react';
import {
  resolveMessage,
  type CatalogResource,
  type Reservation,
  type TimeInterval,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../business/B.ts';
import type { AppSession } from '../../../business/structs/AppSession.ts';
import type { BookingDraftLine } from '../../../business/structs/BookingDraftLine.ts';
import { AppAuthView } from './AppAuthView.tsx';
import { AvailabilityCalendarView } from './AvailabilityCalendarView.tsx';
import { BookingComposerView } from './BookingComposerView.tsx';
import { CatalogExplorerView } from './CatalogExplorerView.tsx';
import { MyReservationsView } from './MyReservationsView.tsx';

type ActiveSection = 'catalog' | 'composer' | 'reservations';

export function AppShellView() {
  const [session, setSession] = useState<AppSession | null>(() => B.auth.getCurrentSession());
  const [activeSection, setActiveSection] = useState<ActiveSection>('catalog');
  const [catalogResources, setCatalogResources] = useState<CatalogResource[]>([]);
  const [selectedResource, setSelectedResource] = useState<CatalogResource | null>(null);
  const [draftLines, setDraftLines] = useState<BookingDraftLine[]>([]);
  const [reservations, setReservations] = useState<Reservation[]>([]);

  const tenantHostLabel =
    typeof window !== 'undefined' && window.location.host
      ? window.location.host
      : 'organizacion.resourcehub.app';

  async function refreshWorkspaceData(activeSession: AppSession): Promise<void> {
    try {
      const [resPage, resList] = await Promise.all([
        B.catalog.listAvailableResources(activeSession.accessToken, 1, 50),
        B.booking.listOwnReservations(activeSession.accessToken, 1, 20),
      ]);
      setCatalogResources(resPage.items);
      setReservations(resList.items);
    } catch {
      // Errors handled explicitly per individual view.
    }
  }

  useEffect(() => {
    if (session) {
      void refreshWorkspaceData(session);
    }
  }, [session?.accessToken]);

  async function handleLogout(): Promise<void> {
    await B.auth.logout();
    setSession(null);
    setReservations([]);
    setDraftLines([]);
  }

  function handleAddToComposer(
    resource: CatalogResource,
    window?: TimeInterval,
    requestedUnits = 1,
    maxSelectableUnits?: number
  ): void {
    const newLine: BookingDraftLine = {
      resourceId: resource.id,
      startAt: window?.startAt ?? '2026-12-10T10:00:00Z',
      endAt: window?.endAt ?? '2026-12-10T11:00:00Z',
      requestedUnits,
      maxSelectableUnits,
    };
    setDraftLines((prev) => [...prev, newLine]);
    setActiveSection('composer');
  }

  return (
    <div className="app-frame">
      <header className="topbar">
        <div className="topbar-inner">
          <div>
            <span className="brand-mark">ResourceHub</span>
            <h1 className="site-title">{resolveMessage('app.title')}</h1>
          </div>
          <div className="topbar-meta">
            <span className="host-badge" data-testid="tenant-host-badge">
              {tenantHostLabel}
            </span>
            {session ? (
              <button
                type="button"
                className="btn-secondary"
                onClick={() => void handleLogout()}
                data-testid="app-logout-btn"
              >
                {resolveMessage('app.nav.logout')}
              </button>
            ) : null}
          </div>
        </div>

        {session ? (
          <nav className="primary-nav" aria-label="Navegación WebCliente">
            <button
              type="button"
              className={activeSection === 'catalog' ? 'nav-tab is-active' : 'nav-tab'}
              onClick={() => setActiveSection('catalog')}
              data-testid="nav-tab-catalog"
            >
              {resolveMessage('app.nav.catalog')}
            </button>
            <button
              type="button"
              className={activeSection === 'composer' ? 'nav-tab is-active' : 'nav-tab'}
              onClick={() => setActiveSection('composer')}
              data-testid="nav-tab-composer"
            >
              {resolveMessage('app.nav.composer')} ({draftLines.length})
            </button>
            <button
              type="button"
              className={activeSection === 'reservations' ? 'nav-tab is-active' : 'nav-tab'}
              onClick={() => setActiveSection('reservations')}
              data-testid="nav-tab-reservations"
            >
              {resolveMessage('app.nav.reservations')} ({reservations.length})
            </button>
          </nav>
        ) : null}
      </header>

      <main className="main-container">
        {!session ? (
          <AppAuthView tenantHostLabel={tenantHostLabel} onAuthenticated={setSession} />
        ) : activeSection === 'catalog' ? (
          <div className="split-layout">
            <CatalogExplorerView
              accessToken={session.accessToken}
              selectedResourceId={selectedResource?.id ?? null}
              onSelectForAvailability={(resource) => setSelectedResource(resource)}
              onAddToComposer={(resource) => handleAddToComposer(resource)}
            />
            <AvailabilityCalendarView
              accessToken={session.accessToken}
              resource={selectedResource}
              onPickWindowForBooking={(resourceId, win, requestedUnits, remainingCapacity) => {
                const match = catalogResources.find((r) => r.id === resourceId);
                if (match) {
                  handleAddToComposer(match, win, requestedUnits ?? 1, remainingCapacity);
                }
              }}
            />
          </div>
        ) : activeSection === 'composer' ? (
          <BookingComposerView
            accessToken={session.accessToken}
            resources={catalogResources}
            lines={draftLines}
            onChangeLines={setDraftLines}
            onBookingCreated={async () => {
              await refreshWorkspaceData(session);
              setActiveSection('reservations');
            }}
          />
        ) : (
          <MyReservationsView
            accessToken={session.accessToken}
            reservations={reservations}
            onRefresh={() => refreshWorkspaceData(session)}
          />
        )}
      </main>
    </div>
  );
}
