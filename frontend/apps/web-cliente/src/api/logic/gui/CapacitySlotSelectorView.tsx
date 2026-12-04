import { useState } from 'react';
import {
  resolveMessage,
  type CapacityWindow,
  type TimeInterval,
} from '@resourcehub/shared-ui-contracts';
import { formatIsoUtcCompact } from '../../utils/AccessibilityUtils.ts';

export interface CapacitySlotSelectorViewProps {
  totalCapacity: number;
  windows: CapacityWindow[];
  onPickWindow: (
    window: TimeInterval,
    requestedUnits: number,
    remainingCapacity: number
  ) => void;
}

export function CapacitySlotSelectorView({
  totalCapacity,
  windows,
  onPickWindow,
}: CapacitySlotSelectorViewProps) {
  const [unitsByIndex, setUnitsByIndex] = useState<Record<number, number>>({});

  if (windows.length === 0) {
    return <p className="empty-state">No hay huecos libres en el rango consultado.</p>;
  }

  return (
    <div data-testid="capacity-slot-selector">
      <p className="muted-text">{resolveMessage('app.capacity.heading')}</p>
      <ul className="window-list">
        {windows.map((win, idx) => {
          const exhausted = win.remainingCapacity <= 0;
          const selectedUnits = unitsByIndex[idx] ?? 1;
          return (
            <li key={`${win.startAt}-${idx}`} className="window-row">
              <div>
                <div>
                  {formatIsoUtcCompact(win.startAt)} → {formatIsoUtcCompact(win.endAt)}
                </div>
                <small className="muted-text" data-testid={`window-capacity-${idx}`}>
                  {resolveMessage('app.capacity.remainingLabel')}:{' '}
                  <strong>
                    {win.remainingCapacity} / {totalCapacity}
                  </strong>
                  {exhausted ? ` (${resolveMessage('app.capacity.exhausted')})` : ''}
                </small>
              </div>
              <div className="tile-actions">
                <label htmlFor={`cap-units-${idx}`} className="muted-text">
                  {resolveMessage('app.capacity.unitsLabel')}
                </label>
                <input
                  id={`cap-units-${idx}`}
                  type="number"
                  min={1}
                  max={Math.max(1, win.remainingCapacity)}
                  step={1}
                  disabled={exhausted}
                  value={selectedUnits}
                  onChange={(e) =>
                    setUnitsByIndex((prev) => ({
                      ...prev,
                      [idx]: Number(e.target.value),
                    }))
                  }
                  style={{ width: '4.5rem' }}
                  data-testid={`capacity-units-input-${idx}`}
                />
                <button
                  type="button"
                  className="btn-secondary"
                  disabled={exhausted}
                  onClick={() =>
                    onPickWindow(
                      { startAt: win.startAt, endAt: win.endAt },
                      selectedUnits,
                      win.remainingCapacity
                    )
                  }
                  data-testid={`pick-window-${idx}`}
                >
                  Usar ventana
                </button>
              </div>
            </li>
          );
        })}
      </ul>
    </div>
  );
}
