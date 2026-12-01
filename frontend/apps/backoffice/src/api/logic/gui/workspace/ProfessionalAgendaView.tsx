import { useEffect, useState } from 'react';
import {
  resolveMessage,
  type ProfessionalAgenda,
  type ProfessionalSessionCancelResult,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';
import { formatIsoUtcCompact } from '../../../utils/AccessibilityUtils.ts';
import { SessionCancelModalView } from './SessionCancelModalView.tsx';

export interface ProfessionalAgendaViewProps {
  accessToken: string;
}

export function ProfessionalAgendaView({ accessToken }: ProfessionalAgendaViewProps) {
  const [agenda, setAgenda] = useState<ProfessionalAgenda | null>(null);
  const [showCancelModal, setShowCancelModal] = useState(false);
  const [selectedWindow, setSelectedWindow] = useState({
    startAt: '2026-12-10T10:00:00Z',
    endAt: '2026-12-10T12:00:00Z',
  });
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function loadAgenda(): Promise<void> {
    try {
      const data = await B.workspaceAgenda.getAgenda(accessToken);
      setAgenda(data);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    }
  }

  useEffect(() => {
    void loadAgenda();
  }, [accessToken]);

  async function handleCancelled(result: ProfessionalSessionCancelResult): Promise<void> {
    setShowCancelModal(false);
    setAlert({
      kind: 'success',
      message: `Sesión cancelada en cascada: ${result.cancelledReservationsCount} reservas liberadas (${result.notificationsEmitted} avisos).`,
    });
    await loadAgenda();
  }

  return (
    <section className="card" aria-labelledby="ws-agenda-heading">
      <div className="section-header">
        <div>
          <h2 id="ws-agenda-heading">{resolveMessage('backoffice.workspace.agendaHeading')}</h2>
          {agenda ? (
            <p className="muted-text" data-testid="ws-person-resource-label">
              Recurso PERSON vinculado: <strong>{agenda.resourceName}</strong> ({agenda.resourceCode})
            </p>
          ) : null}
        </div>
        <div className="tile-actions">
          <button type="button" className="btn-secondary" onClick={() => void loadAgenda()}>
            {resolveMessage('common.actions.refresh')}
          </button>
          {agenda ? (
            <button
              type="button"
              className="btn-danger"
              onClick={() => setShowCancelModal(true)}
              data-testid="ws-open-cancel-modal"
            >
              {resolveMessage('backoffice.workspace.cancelSession')}
            </button>
          ) : null}
        </div>
      </div>

      <p className="scope-banner" data-testid="ws-scope-guard-notice">
        {resolveMessage('backoffice.workspace.restrictedConsoleNotice')}
      </p>

      {alert ? (
        <div
          className={`alert ${alert.kind === 'error' ? 'alert-error' : 'alert-success'}`}
          role="alert"
          data-testid="ws-agenda-alert"
        >
          {alert.message}
        </div>
      ) : null}

      {!agenda ? (
        <p aria-live="polite">Cargando agenda…</p>
      ) : agenda.items.length === 0 ? (
        <p className="empty-state" data-testid="ws-agenda-empty">
          No hay citas programadas en tu agenda actual.
        </p>
      ) : (
        <ul className="reservation-list" data-testid="ws-agenda-list">
          {agenda.items.map((item) => (
            <li key={item.lineId} className="reservation-card" data-testid={`ws-agenda-item-${item.reservationId}`}>
              <div className="res-header">
                <div>
                  <span className="status-badge">{item.reservationStatus}</span>
                  <strong className="res-id">Cita #{item.reservationId.slice(0, 8)}</strong>
                </div>
                <button
                  type="button"
                  className="btn-secondary"
                  onClick={() => {
                    setSelectedWindow({ startAt: item.startAt, endAt: item.endAt });
                    setShowCancelModal(true);
                  }}
                >
                  Seleccionar franja
                </button>
              </div>
              <p className="muted-text">
                {formatIsoUtcCompact(item.startAt)} → {formatIsoUtcCompact(item.endAt)} · Titular opaco:{' '}
                <code>{item.holderId.slice(0, 8)}</code>
              </p>
            </li>
          ))}
        </ul>
      )}

      {showCancelModal && agenda ? (
        <SessionCancelModalView
          accessToken={accessToken}
          resourceId={agenda.personResourceId}
          defaultStartAt={selectedWindow.startAt}
          defaultEndAt={selectedWindow.endAt}
          onClose={() => setShowCancelModal(false)}
          onCancelled={handleCancelled}
        />
      ) : null}
    </section>
  );
}
