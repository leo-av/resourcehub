import { useState } from 'react';
import {
  resolveMessage,
  type Reservation,
  type ReservationHistoryEntry,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../business/B.ts';
import { buildErrorAlert } from '../../base/ViewBase.ts';
import type { ViewAlert } from '../../structs/ViewAlert.ts';
import { formatIsoUtcCompact, labelReservationStatus } from '../../utils/AccessibilityUtils.ts';
import { ReservationHistoryView } from './ReservationHistoryView.tsx';
import { ReservationModifyModalView } from './ReservationModifyModalView.tsx';

export interface MyReservationsViewProps {
  accessToken: string;
  reservations: Reservation[];
  onRefresh: () => Promise<void>;
}

export function MyReservationsView({
  accessToken,
  reservations,
  onRefresh,
}: MyReservationsViewProps) {
  const [editing, setEditing] = useState<Reservation | null>(null);
  const [historyEntries, setHistoryEntries] = useState<ReservationHistoryEntry[] | null>(null);
  const [historyTargetId, setHistoryTargetId] = useState<string | null>(null);
  const [alert, setAlert] = useState<ViewAlert | null>(null);
  const [cancellingId, setCancellingId] = useState<string | null>(null);
  const [loadingHistoryId, setLoadingHistoryId] = useState<string | null>(null);

  async function handleCancel(reservationId: string): Promise<void> {
    setCancellingId(reservationId);
    setAlert(null);
    try {
      await B.booking.cancelBooking(accessToken, reservationId);
      setAlert({ kind: 'success', message: `Reserva ${reservationId} cancelada.` });
      await onRefresh();
    } catch (err) {
      setAlert(buildErrorAlert(err));
    } finally {
      setCancellingId(null);
    }
  }

  async function handleShowHistory(reservationId: string): Promise<void> {
    setLoadingHistoryId(reservationId);
    setAlert(null);
    try {
      const entries = await B.history.loadHistory(accessToken, reservationId);
      setHistoryTargetId(reservationId);
      setHistoryEntries(entries);
    } catch (err) {
      setAlert(buildErrorAlert(err));
    } finally {
      setLoadingHistoryId(null);
    }
  }

  return (
    <section className="card" aria-labelledby="my-reservations-heading">
      <div className="section-header">
        <div>
          <h2 id="my-reservations-heading">{resolveMessage('app.reservations.heading')}</h2>
          <p className="muted-text">Reservas activas e históricas vinculadas a tu usuario.</p>
        </div>
        <button type="button" className="btn-secondary" onClick={() => void onRefresh()}>
          {resolveMessage('common.actions.refresh')}
        </button>
      </div>

      {alert ? (
        <div
          className={`alert ${alert.kind === 'error' ? 'alert-error' : 'alert-success'}`}
          role="alert"
          data-testid="reservations-alert"
        >
          {alert.code ? <strong>Error {alert.code}: </strong> : null}
          {alert.message}
        </div>
      ) : null}

      {reservations.length === 0 ? (
        <p className="empty-state">{resolveMessage('app.reservations.empty')}</p>
      ) : (
        <ul className="reservation-list" data-testid="my-reservations-list">
          {reservations.map((res) => (
            <li key={res.id} className="reservation-card" data-testid={`reservation-card-${res.id}`}>
              <div className="res-header">
                <div>
                  <span className={`status-badge status-${res.status.toLowerCase()}`}>
                    {labelReservationStatus(res.status)}
                  </span>
                  <strong className="res-id">Reserva #{res.id.slice(0, 8)}</strong>
                </div>
                <div className="res-actions">
                  {res.status === 'CONFIRMED' || res.status === 'PENDING' ? (
                    <>
                      <button
                        type="button"
                        className="btn-secondary"
                        onClick={() => setEditing(res)}
                        data-testid={`modify-res-${res.id}`}
                      >
                        {resolveMessage('app.reservations.modify')}
                      </button>
                      <button
                        type="button"
                        className="btn-danger"
                        disabled={cancellingId === res.id}
                        onClick={() => void handleCancel(res.id)}
                        data-testid={`cancel-res-${res.id}`}
                      >
                        {resolveMessage('app.reservations.cancel')}
                      </button>
                    </>
                  ) : null}
                  <button
                    type="button"
                    className="btn-ghost"
                    disabled={loadingHistoryId === res.id}
                    onClick={() => void handleShowHistory(res.id)}
                    data-testid={`history-res-${res.id}`}
                  >
                    {resolveMessage('app.reservations.history')}
                  </button>
                </div>
              </div>

              <ul className="line-summary-list">
                {res.lines.map((ln) => (
                  <li key={ln.id}>
                    Línea {ln.lineNumber}: recurso <code>{ln.resourceId.slice(0, 8)}</code> ·{' '}
                    {formatIsoUtcCompact(ln.startAt)} → {formatIsoUtcCompact(ln.endAt)} ·{' '}
                    <strong>{ln.requestedUnits} plaza(s)</strong> ({ln.status})
                  </li>
                ))}
              </ul>
            </li>
          ))}
        </ul>
      )}

      {editing ? (
        <ReservationModifyModalView
          accessToken={accessToken}
          reservation={editing}
          onClose={() => setEditing(null)}
          onModified={async () => {
            setEditing(null);
            await onRefresh();
          }}
        />
      ) : null}

      {historyEntries && historyTargetId ? (
        <ReservationHistoryView
          reservationId={historyTargetId}
          entries={historyEntries}
          onClose={() => {
            setHistoryEntries(null);
            setHistoryTargetId(null);
          }}
        />
      ) : null}
    </section>
  );
}
