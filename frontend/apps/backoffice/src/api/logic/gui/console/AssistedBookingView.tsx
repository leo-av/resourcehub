import { useState, type FormEvent } from 'react';
import {
  resolveMessage,
  type BackOfficeReservation,
  type CatalogResource,
  type EffectiveAvailability,
  type UserManagement,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';
import { formatIsoUtcCompact } from '../../../utils/AccessibilityUtils.ts';
import { CapacitySlotSelectorView } from './CapacitySlotSelectorView.tsx';

export interface AssistedBookingViewProps {
  accessToken: string;
  users: UserManagement[];
  resources: CatalogResource[];
  reservations: BackOfficeReservation[];
  onRefresh: () => Promise<void>;
}

export function AssistedBookingView({
  accessToken,
  users,
  resources,
  reservations,
  onRefresh,
}: AssistedBookingViewProps) {
  const [holderUserId, setHolderUserId] = useState(users[0]?.id ?? '');
  const [resourceId, setResourceId] = useState(resources[0]?.id ?? '');
  const [startAt, setStartAt] = useState('2026-12-10T10:00:00Z');
  const [endAt, setEndAt] = useState('2026-12-10T11:00:00Z');
  const [requestedUnits, setRequestedUnits] = useState(1);
  const [availability, setAvailability] = useState<EffectiveAvailability | null>(null);
  const [alert, setAlert] = useState<ViewAlert | null>(null);
  const [busy, setBusy] = useState(false);

  const effectiveHolderId = holderUserId || users[0]?.id || '';
  const effectiveResourceId = resourceId || resources[0]?.id || '';

  async function handleCheckCapacity(): Promise<void> {
    if (!effectiveResourceId) return;
    setBusy(true);
    setAlert(null);
    try {
      const avail = await B.consoleBooking.getEffectiveAvailability(
        accessToken,
        effectiveResourceId,
        '2026-12-10T08:00:00Z',
        '2026-12-10T20:00:00Z'
      );
      setAvailability(avail);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleCreateAssisted(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setBusy(true);
    setAlert(null);
    try {
      const created = await B.consoleBooking.createAssistedBooking(accessToken, effectiveHolderId, [
        {
          resourceId: effectiveResourceId,
          startAt,
          endAt,
          requestedUnits: Number(requestedUnits),
        },
      ]);
      setAlert({
        kind: 'success',
        message: `Reserva asistida ${created.id.slice(0, 8)} confirmada (holder != requester, ${Number(requestedUnits)} plaza(s)).`,
      });
      await onRefresh();
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleCancel(reservationId: string): Promise<void> {
    setBusy(true);
    setAlert(null);
    try {
      await B.consoleBooking.cancelBooking(accessToken, reservationId);
      setAlert({ kind: 'success', message: `Reserva ${reservationId.slice(0, 8)} cancelada.` });
      await onRefresh();
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card" aria-labelledby="assisted-booking-heading">
      <div className="section-header">
        <div>
          <h2 id="assisted-booking-heading">{resolveMessage('backoffice.console.assistedHeading')}</h2>
          <p className="muted-text">
            Creación por operador con titular distinto (holder != requester), plazas capacity &gt;= 1 e hidratación DTD-005.
          </p>
        </div>
        <button type="button" className="btn-secondary" onClick={() => void onRefresh()}>
          {resolveMessage('common.actions.refresh')}
        </button>
      </div>

      {alert ? (
        <div
          className={`alert ${alert.kind === 'error' ? 'alert-error' : 'alert-success'}`}
          role="alert"
          data-testid="assisted-alert"
        >
          {alert.code ? <strong>Error {alert.code}: </strong> : null}
          {alert.message}
        </div>
      ) : null}

      <form onSubmit={handleCreateAssisted} className="inline-form card-subpanel">
        <div className="field-group">
          <label htmlFor="ab-holder">Titular (holder)</label>
          <select
            id="ab-holder"
            value={effectiveHolderId}
            onChange={(e) => setHolderUserId(e.target.value)}
            data-testid="assisted-holder-select"
          >
            {users.map((u) => (
              <option key={u.id} value={u.id}>
                {u.fullName} ({u.role})
              </option>
            ))}
          </select>
        </div>

        <div className="field-group">
          <label htmlFor="ab-resource">Recurso</label>
          <select
            id="ab-resource"
            value={effectiveResourceId}
            onChange={(e) => {
              setResourceId(e.target.value);
              setAvailability(null);
            }}
            data-testid="assisted-resource-select"
          >
            {resources.map((r) => (
              <option key={r.id} value={r.id}>
                {r.name} ({r.code}) · cap. {r.capacity}
              </option>
            ))}
          </select>
        </div>

        <div className="field-group">
          <label htmlFor="ab-start">Inicio (UTC)</label>
          <input id="ab-start" type="text" value={startAt} onChange={(e) => setStartAt(e.target.value)} />
        </div>

        <div className="field-group">
          <label htmlFor="ab-end">Fin (UTC)</label>
          <input id="ab-end" type="text" value={endAt} onChange={(e) => setEndAt(e.target.value)} />
        </div>

        <div className="field-group">
          <label htmlFor="ab-units">{resolveMessage('backoffice.console.capacity.unitsLabel')}</label>
          <input
            id="ab-units"
            type="number"
            min={1}
            step={1}
            value={requestedUnits}
            onChange={(e) => setRequestedUnits(Number(e.target.value))}
            data-testid="assisted-units-input"
          />
        </div>

        <button
          type="button"
          className="btn-secondary"
          disabled={busy}
          onClick={() => void handleCheckCapacity()}
          data-testid="assisted-check-capacity-btn"
        >
          {resolveMessage('backoffice.console.capacity.checkButton')}
        </button>

        <button type="submit" className="btn-primary" disabled={busy} data-testid="assisted-submit-btn">
          Crear reserva asistida
        </button>
      </form>

      {availability ? (
        <CapacitySlotSelectorView
          availability={availability}
          selectedUnits={requestedUnits}
          onSelectWindow={(win, units) => {
            setStartAt(win.startAt);
            setEndAt(win.endAt);
            setRequestedUnits(units);
          }}
        />
      ) : null}

      <table className="data-table" data-testid="assisted-reservations-table">
        <thead>
          <tr>
            <th>Reserva</th>
            <th>Titular (holderSummary)</th>
            <th>Solicitante (requesterSummary)</th>
            <th>Franja</th>
            <th>Plazas</th>
            <th>Estado</th>
            <th>Acción</th>
          </tr>
        </thead>
        <tbody>
          {reservations.map((item) => (
            <tr key={item.reservation.id} data-testid={`assisted-row-${item.reservation.id}`}>
              <td>#{item.reservation.id.slice(0, 8)}</td>
              <td>{item.holderSummary.displayName}</td>
              <td>{item.requesterSummary.displayName}</td>
              <td>
                {item.reservation.lines[0]
                  ? `${formatIsoUtcCompact(item.reservation.lines[0].startAt)} → ${formatIsoUtcCompact(item.reservation.lines[0].endAt)}`
                  : '—'}
              </td>
              <td>{item.reservation.lines[0]?.requestedUnits ?? 1}</td>
              <td>
                <span className="code-chip">{item.reservation.status}</span>
              </td>
              <td>
                {item.reservation.status === 'CONFIRMED' ? (
                  <button
                    type="button"
                    className="btn-danger"
                    disabled={busy}
                    onClick={() => void handleCancel(item.reservation.id)}
                  >
                    Cancelar
                  </button>
                ) : (
                  '—'
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
