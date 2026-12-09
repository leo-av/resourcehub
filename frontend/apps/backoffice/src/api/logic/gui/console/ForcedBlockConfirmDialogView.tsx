import {
  resolveMessage,
  type BlockConflictPreview,
} from '@resourcehub/shared-ui-contracts';
import { formatIsoUtcCompact } from '../../../utils/AccessibilityUtils.ts';

export interface ForcedBlockConfirmDialogViewProps {
  preview: BlockConflictPreview;
  reason: string;
  busy: boolean;
  onCancel: () => void;
  onConfirmForce: () => Promise<void>;
}

export function ForcedBlockConfirmDialogView({
  preview,
  reason,
  busy,
  onCancel,
  onConfirmForce,
}: ForcedBlockConfirmDialogViewProps) {
  return (
    <div
      className="modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-labelledby="forced-block-dialog-title"
      data-testid="forced-block-dialog"
    >
      <div className="modal-panel">
        <div className="section-header">
          <h3 id="forced-block-dialog-title">
            {resolveMessage('backoffice.console.forcedBlock.heading')}
          </h3>
          <button
            type="button"
            className="btn-ghost"
            onClick={onCancel}
            disabled={busy}
            data-testid="forced-block-close-btn"
          >
            {resolveMessage('common.actions.close')}
          </button>
        </div>

        <div className="alert alert-error" role="alert" data-testid="forced-block-warning">
          <strong>Código 400401 (Confirmación requerida):</strong>{' '}
          {resolveMessage('backoffice.console.forcedBlock.warning')}
        </div>

        <p className="muted-text">
          Franja bloqueada: <strong>{formatIsoUtcCompact(preview.startAt)}</strong> →{' '}
          <strong>{formatIsoUtcCompact(preview.endAt)}</strong> · Motivo:{' '}
          <strong>{reason || 'Bloqueo manual operativo'}</strong> · Reservas afectadas:{' '}
          <strong data-testid="forced-block-conflict-count">{preview.conflictingCount}</strong>
        </p>

        <table className="data-table" data-testid="forced-block-conflicts-table">
          <thead>
            <tr>
              <th>Reserva</th>
              <th>Titular (UUID)</th>
              <th>Estado</th>
              <th>Franja</th>
              <th>Plazas</th>
            </tr>
          </thead>
          <tbody>
            {preview.conflictingReservations.map((item) => (
              <tr key={item.reservationId} data-testid={`conflict-row-${item.reservationId}`}>
                <td>#{item.reservationId.slice(0, 8)}</td>
                <td>
                  <code>{item.holderId.slice(0, 8)}</code>
                </td>
                <td>
                  <span className="code-chip">{item.status}</span>
                </td>
                <td>
                  {formatIsoUtcCompact(item.startAt)} → {formatIsoUtcCompact(item.endAt)}
                </td>
                <td>{item.requestedUnits}</td>
              </tr>
            ))}
          </tbody>
        </table>

        <div className="tile-actions" style={{ marginTop: '1rem' }}>
          <button
            type="button"
            className="btn-secondary"
            disabled={busy}
            onClick={onCancel}
            data-testid="forced-block-cancel-btn"
          >
            {resolveMessage('backoffice.console.forcedBlock.cancelButton')}
          </button>
          <button
            type="button"
            className="btn-danger"
            disabled={busy}
            onClick={() => void onConfirmForce()}
            data-testid="forced-block-confirm-btn"
          >
            {busy ? 'Aplicando bloqueo forzado…' : resolveMessage('backoffice.console.forcedBlock.confirmButton')}
          </button>
        </div>
      </div>
    </div>
  );
}
