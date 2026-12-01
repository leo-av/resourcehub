import { useState, type FormEvent } from 'react';
import {
  resolveMessage,
  type CatalogResource,
  type EffectiveAvailability,
  type TimeInterval,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../business/B.ts';
import { buildErrorAlert } from '../../base/ViewBase.ts';
import type { ViewAlert } from '../../structs/ViewAlert.ts';
import { formatIsoUtcCompact } from '../../utils/AccessibilityUtils.ts';

export interface AvailabilityCalendarViewProps {
  accessToken: string;
  resource: CatalogResource | null;
  onPickWindowForBooking: (resourceId: string, window: TimeInterval) => void;
}

export function AvailabilityCalendarView({
  accessToken,
  resource,
  onPickWindowForBooking,
}: AvailabilityCalendarViewProps) {
  const [startAt, setStartAt] = useState('2026-12-10T08:00:00Z');
  const [endAt, setEndAt] = useState('2026-12-10T18:00:00Z');
  const [availability, setAvailability] = useState<EffectiveAvailability | null>(null);
  const [loading, setLoading] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function handleQuery(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    if (!resource) return;
    setLoading(true);
    setAlert(null);
    try {
      const result = await B.catalog.getEffectiveAvailability(
        accessToken,
        resource.id,
        startAt.trim(),
        endAt.trim()
      );
      setAvailability(result);
    } catch (err) {
      setAlert(buildErrorAlert(err));
      setAvailability(null);
    } finally {
      setLoading(false);
    }
  }

  return (
    <section className="card" aria-labelledby="availability-heading">
      <h2 id="availability-heading">{resolveMessage('app.catalog.windowsHeading')}</h2>
      {!resource ? (
        <p className="muted-text">
          Selecciona un recurso del catálogo para consultar su disponibilidad efectiva en tiempo real.
        </p>
      ) : (
        <>
          <p className="selected-pill">
            Recurso seleccionado: <strong>{resource.name}</strong> ({resource.code})
          </p>

          <form onSubmit={handleQuery} className="inline-form">
            <div className="field-group">
              <label htmlFor="avail-start-at">{resolveMessage('app.catalog.fromLabel')}</label>
              <input
                id="avail-start-at"
                type="text"
                value={startAt}
                onChange={(e) => setStartAt(e.target.value)}
                required
              />
            </div>

            <div className="field-group">
              <label htmlFor="avail-end-at">{resolveMessage('app.catalog.toLabel')}</label>
              <input
                id="avail-end-at"
                type="text"
                value={endAt}
                onChange={(e) => setEndAt(e.target.value)}
                required
              />
            </div>

            <button
              type="submit"
              className="btn-primary"
              disabled={loading}
              data-testid="query-availability-btn"
            >
              {loading ? 'Consultando…' : 'Consultar ventanas'}
            </button>
          </form>

          {alert ? (
            <div className="alert alert-error" role="alert" data-testid="availability-error">
              <strong>Error {alert.code}:</strong> {alert.message}
            </div>
          ) : null}

          {availability ? (
            <div className="windows-panel" data-testid="availability-windows-panel">
              <p className="muted-text">
                Capacidad efectiva: <strong>{availability.capacity}</strong> · Estado:{' '}
                <strong>{availability.resourceStatus}</strong>
              </p>
              {availability.availableWindows.length === 0 ? (
                <p className="empty-state">No hay huecos libres en el rango consultado.</p>
              ) : (
                <ul className="window-list">
                  {availability.availableWindows.map((win, idx) => (
                    <li key={`${win.startAt}-${idx}`} className="window-row">
                      <span>
                        {formatIsoUtcCompact(win.startAt)} → {formatIsoUtcCompact(win.endAt)}
                      </span>
                      <button
                        type="button"
                        className="btn-secondary"
                        onClick={() => onPickWindowForBooking(resource.id, win)}
                        data-testid={`pick-window-${idx}`}
                      >
                        Usar ventana
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          ) : null}
        </>
      )}
    </section>
  );
}
