import { resolveMessage, type ReservationHistoryEntry } from '@resourcehub/shared-ui-contracts';
import { formatIsoUtcCompact } from '../../utils/AccessibilityUtils.ts';

export interface ReservationHistoryViewProps {
  reservationId: string;
  entries: ReservationHistoryEntry[];
  onClose: () => void;
}

export function ReservationHistoryView({
  reservationId,
  entries,
  onClose,
}: ReservationHistoryViewProps) {
  return (
    <aside className="history-drawer" aria-labelledby="res-history-heading" data-testid="reservation-history-panel">
      <div className="section-header">
        <h3 id="res-history-heading">
          {resolveMessage('app.reservations.historyHeading')} #{reservationId.slice(0, 8)}
        </h3>
        <button type="button" className="btn-ghost" onClick={onClose}>
          {resolveMessage('common.actions.close')}
        </button>
      </div>

      {entries.length === 0 ? (
        <p className="empty-state">Sin eventos registrados.</p>
      ) : (
        <ol className="history-timeline">
          {entries.map((entry) => (
            <li key={entry.id}>
              <strong>{entry.changeType}</strong> ({entry.previousStatus ?? '—'} → {entry.newStatus}) ·{' '}
              <span>{entry.operationalScope}</span> · <time>{formatIsoUtcCompact(entry.occurredAt)}</time>
            </li>
          ))}
        </ol>
      )}
    </aside>
  );
}
