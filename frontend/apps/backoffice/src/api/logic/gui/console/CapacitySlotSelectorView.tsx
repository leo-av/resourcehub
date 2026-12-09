import {
  resolveMessage,
  type CapacityWindow,
  type EffectiveAvailability,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { formatIsoUtcCompact } from '../../../utils/AccessibilityUtils.ts';

export interface CapacitySlotSelectorViewProps {
  availability: EffectiveAvailability;
  onSelectWindow: (win: CapacityWindow, units: number) => void;
  selectedUnits: number;
}

export function CapacitySlotSelectorView({
  availability,
  onSelectWindow,
  selectedUnits,
}: CapacitySlotSelectorViewProps) {
  const windows = B.consoleBooking.deriveCapacityWindows(availability);
  return (
    <div className="windows-panel" data-testid="assisted-capacity-panel">
      <p className="muted-text">
        {resolveMessage('backoffice.console.capacity.heading')}: capacidad base{' '}
        <strong>{availability.capacity}</strong> · Estado:{' '}
        <strong>{availability.resourceStatus}</strong>
      </p>
      {windows.length === 0 ? (
        <p className="empty-state">No hay franjas disponibles en ese rango.</p>
      ) : (
        <ul className="window-list">
          {windows.map((win, idx) => (
            <li key={`${win.startAt}-${idx}`} className="window-row">
              <span>
                {formatIsoUtcCompact(win.startAt)} → {formatIsoUtcCompact(win.endAt)} ·{' '}
                <strong data-testid={`assisted-window-cap-${idx}`}>
                  {win.remainingCapacity} / {availability.capacity} plazas libres
                </strong>
              </span>
              <button
                type="button"
                className="btn-secondary"
                disabled={win.remainingCapacity < 1}
                onClick={() =>
                  onSelectWindow(
                    win,
                    Math.min(Math.max(1, selectedUnits), Math.max(1, win.remainingCapacity))
                  )
                }
                data-testid={`assisted-pick-window-${idx}`}
              >
                Usar franja
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
