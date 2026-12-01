import { useState, type FormEvent } from 'react';
import {
  resolveMessage,
  type ProfessionalSessionCancelResult,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';

export interface SessionCancelModalViewProps {
  accessToken: string;
  resourceId: string;
  defaultStartAt: string;
  defaultEndAt: string;
  onClose: () => void;
  onCancelled: (result: ProfessionalSessionCancelResult) => Promise<void>;
}

export function SessionCancelModalView({
  accessToken,
  resourceId,
  defaultStartAt,
  defaultEndAt,
  onClose,
  onCancelled,
}: SessionCancelModalViewProps) {
  const [sessionStartAt, setSessionStartAt] = useState(defaultStartAt);
  const [sessionEndAt, setSessionEndAt] = useState(defaultEndAt);
  const [reason, setReason] = useState('Incidencia del profesional');
  const [submitting, setSubmitting] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setSubmitting(true);
    setAlert(null);
    try {
      const result = await B.workspaceAgenda.cancelSession(accessToken, {
        resourceId,
        sessionStartAt: sessionStartAt.trim(),
        sessionEndAt: sessionEndAt.trim(),
        reason: reason.trim() || undefined,
      });
      await onCancelled(result);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="ws-cancel-modal-title">
      <div className="modal-panel">
        <div className="section-header">
          <h3 id="ws-cancel-modal-title">{resolveMessage('backoffice.workspace.cancelModalHeading')}</h3>
          <button type="button" className="btn-ghost" onClick={onClose}>
            {resolveMessage('common.actions.close')}
          </button>
        </div>

        <p className="muted-text">
          Esta acción cancelará todas las reservas activas afectadas en la franja seleccionada (RN-RES-012).
        </p>

        {alert ? (
          <div className="alert alert-error" role="alert">
            <strong>Error {alert.code}:</strong> {alert.message}
          </div>
        ) : null}

        <form onSubmit={handleSubmit} className="stack-form">
          <div className="field-group">
            <label htmlFor="ws-cancel-start">Inicio de sesión (UTC)</label>
            <input
              id="ws-cancel-start"
              type="text"
              value={sessionStartAt}
              onChange={(e) => setSessionStartAt(e.target.value)}
            />
          </div>

          <div className="field-group">
            <label htmlFor="ws-cancel-end">Fin de sesión (UTC)</label>
            <input
              id="ws-cancel-end"
              type="text"
              value={sessionEndAt}
              onChange={(e) => setSessionEndAt(e.target.value)}
            />
          </div>

          <div className="field-group">
            <label htmlFor="ws-cancel-reason">{resolveMessage('backoffice.workspace.reasonLabel')}</label>
            <input
              id="ws-cancel-reason"
              type="text"
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              data-testid="ws-cancel-reason-input"
            />
          </div>

          <div className="tile-actions">
            <button type="button" className="btn-secondary" onClick={onClose}>
              {resolveMessage('common.actions.cancel')}
            </button>
            <button
              type="submit"
              className="btn-danger"
              disabled={submitting}
              data-testid="ws-confirm-cancel-session"
            >
              {submitting ? 'Cancelando…' : resolveMessage('backoffice.workspace.cancelSession')}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
