import { useState, type FormEvent } from 'react';
import { resolveMessage, type Reservation } from '@resourcehub/shared-ui-contracts';
import { B } from '../../../business/B.ts';
import type { BookingDraftLine } from '../../../business/structs/BookingDraftLine.ts';
import { buildErrorAlert } from '../../base/ViewBase.ts';
import type { ViewAlert } from '../../structs/ViewAlert.ts';

export interface ReservationModifyModalViewProps {
  accessToken: string;
  reservation: Reservation;
  onClose: () => void;
  onModified: () => Promise<void>;
}

export function ReservationModifyModalView({
  accessToken,
  reservation,
  onClose,
  onModified,
}: ReservationModifyModalViewProps) {
  const [lines, setLines] = useState<BookingDraftLine[]>(
    reservation.lines.map((l) => ({
      resourceId: l.resourceId,
      startAt: l.startAt,
      endAt: l.endAt,
      requestedUnits: l.requestedUnits,
    }))
  );
  const [submitting, setSubmitting] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setSubmitting(true);
    setAlert(null);
    try {
      await B.booking.modifyBooking(accessToken, reservation.id, lines);
      await onModified();
    } catch (err) {
      setAlert(buildErrorAlert(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="modify-modal-title">
      <div className="modal-panel">
        <div className="section-header">
          <h3 id="modify-modal-title">Modificar Reserva #{reservation.id.slice(0, 8)}</h3>
          <button type="button" className="btn-ghost" onClick={onClose}>
            {resolveMessage('common.actions.close')}
          </button>
        </div>

        {alert ? (
          <div className="alert alert-error" role="alert">
            <strong>Error {alert.code}:</strong> {alert.message}
          </div>
        ) : null}

        <form onSubmit={handleSubmit} className="stack-form">
          {lines.map((line, index) => (
            <div key={index} className="line-fieldset">
              <div className="field-group">
                <label htmlFor={`mod-start-${index}`}>Inicio línea {index + 1} (UTC)</label>
                <input
                  id={`mod-start-${index}`}
                  type="text"
                  value={line.startAt}
                  onChange={(e) =>
                    setLines(lines.map((it, i) => (i === index ? { ...it, startAt: e.target.value } : it)))
                  }
                  data-testid={`modify-line-${index}-start`}
                />
              </div>
              <div className="field-group">
                <label htmlFor={`mod-end-${index}`}>Fin línea {index + 1} (UTC)</label>
                <input
                  id={`mod-end-${index}`}
                  type="text"
                  value={line.endAt}
                  onChange={(e) =>
                    setLines(lines.map((it, i) => (i === index ? { ...it, endAt: e.target.value } : it)))
                  }
                  data-testid={`modify-line-${index}-end`}
                />
              </div>
            </div>
          ))}

          <div className="tile-actions">
            <button type="button" className="btn-secondary" onClick={onClose}>
              {resolveMessage('common.actions.cancel')}
            </button>
            <button
              type="submit"
              className="btn-primary"
              disabled={submitting}
              data-testid="confirm-modify-btn"
            >
              {submitting ? 'Guardando…' : resolveMessage('app.reservations.confirmModify')}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
