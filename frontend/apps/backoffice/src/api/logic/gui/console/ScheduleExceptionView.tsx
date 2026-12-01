import { useState, type FormEvent } from 'react';
import {
  resolveMessage,
  type CatalogResource,
  type ExceptionType,
  type TemporalBlock,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';

export interface ScheduleExceptionViewProps {
  accessToken: string;
  resources: CatalogResource[];
}

export function ScheduleExceptionView({ accessToken, resources }: ScheduleExceptionViewProps) {
  const [resourceId, setResourceId] = useState(resources[0]?.id ?? '');
  const [dayOfWeek, setDayOfWeek] = useState(1);
  const [startLocalTime, setStartLocalTime] = useState('08:00');
  const [endLocalTime, setEndLocalTime] = useState('20:00');

  const [exceptionDate, setExceptionDate] = useState('2026-12-25');
  const [exceptionType, setExceptionType] = useState<ExceptionType>('CLOSED');

  const [blockStartAt, setBlockStartAt] = useState('2026-12-12T09:00:00Z');
  const [blockEndAt, setBlockEndAt] = useState('2026-12-12T10:00:00Z');
  const [blocks, setBlocks] = useState<TemporalBlock[]>([]);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  const effectiveResourceId = resourceId || resources[0]?.id || '';

  async function handleSaveSchedule(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setAlert(null);
    try {
      await B.consoleBooking.replaceWeeklySchedules(accessToken, effectiveResourceId, [
        { dayOfWeek, startLocalTime, endLocalTime },
      ]);
      setAlert({ kind: 'success', message: 'Horario semanal actualizado correctamente.' });
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    }
  }

  async function handleCreateException(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setAlert(null);
    try {
      await B.consoleBooking.createException(accessToken, effectiveResourceId, {
        exceptionDate,
        type: exceptionType,
        reason: 'Ajuste de calendario',
      });
      setAlert({ kind: 'success', message: `Excepción ${exceptionType} registrada.` });
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    }
  }

  async function handleCreateBlock(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setAlert(null);
    try {
      const created = await B.consoleBooking.createTemporalBlock(accessToken, effectiveResourceId, {
        origin: 'MANUAL',
        startAt: blockStartAt,
        endAt: blockEndAt,
        forcedConfirmation: false,
        reason: 'Mantenimiento base',
      });
      setBlocks((prev) => [created, ...prev]);
      setAlert({ kind: 'success', message: `Bloqueo ${created.id.slice(0, 8)} creado.` });
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    }
  }

  async function handleReleaseBlock(blockId: string): Promise<void> {
    setAlert(null);
    try {
      const released = await B.consoleBooking.releaseTemporalBlock(accessToken, blockId);
      setBlocks((prev) => prev.map((b) => (b.id === blockId ? released : b)));
      setAlert({ kind: 'success', message: `Bloqueo ${blockId.slice(0, 8)} liberado lógicamente.` });
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    }
  }

  return (
    <section className="card" aria-labelledby="schedules-heading">
      <div className="section-header">
        <h2 id="schedules-heading">{resolveMessage('backoffice.console.schedulesHeading')}</h2>
        <div className="field-group">
          <label htmlFor="sched-res-select">Recurso objetivo</label>
          <select
            id="sched-res-select"
            value={effectiveResourceId}
            onChange={(e) => setResourceId(e.target.value)}
            data-testid="sched-resource-select"
          >
            {resources.map((r) => (
              <option key={r.id} value={r.id}>
                {r.name} ({r.code})
              </option>
            ))}
          </select>
        </div>
      </div>

      {alert ? (
        <div
          className={`alert ${alert.kind === 'error' ? 'alert-error' : 'alert-success'}`}
          role="alert"
          data-testid="sched-alert"
        >
          {alert.message}
        </div>
      ) : null}

      <div className="three-col-grid">
        <form onSubmit={handleSaveSchedule} className="card-subpanel stack-form">
          <h3>Horario Semanal</h3>
          <div className="field-group">
            <label htmlFor="sched-dow">Día semana (1-7)</label>
            <input
              id="sched-dow"
              type="number"
              min={1}
              max={7}
              value={dayOfWeek}
              onChange={(e) => setDayOfWeek(Number(e.target.value))}
            />
          </div>
          <div className="field-group">
            <label htmlFor="sched-start">Hora inicio</label>
            <input
              id="sched-start"
              type="text"
              value={startLocalTime}
              onChange={(e) => setStartLocalTime(e.target.value)}
            />
          </div>
          <div className="field-group">
            <label htmlFor="sched-end">Hora fin</label>
            <input
              id="sched-end"
              type="text"
              value={endLocalTime}
              onChange={(e) => setEndLocalTime(e.target.value)}
            />
          </div>
          <button type="submit" className="btn-primary" data-testid="save-schedule-btn">
            Guardar horario
          </button>
        </form>

        <form onSubmit={handleCreateException} className="card-subpanel stack-form">
          <h3>Excepción de Calendario</h3>
          <div className="field-group">
            <label htmlFor="exc-date">Fecha</label>
            <input
              id="exc-date"
              type="date"
              value={exceptionDate}
              onChange={(e) => setExceptionDate(e.target.value)}
            />
          </div>
          <div className="field-group">
            <label htmlFor="exc-type">Tipo</label>
            <select
              id="exc-type"
              value={exceptionType}
              onChange={(e) => setExceptionType(e.target.value as ExceptionType)}
            >
              <option value="CLOSED">CLOSED</option>
              <option value="CUSTOM_HOURS">CUSTOM_HOURS</option>
            </select>
          </div>
          <button type="submit" className="btn-secondary" data-testid="save-exception-btn">
            Registrar excepción
          </button>
        </form>

        <form onSubmit={handleCreateBlock} className="card-subpanel stack-form">
          <h3>Bloqueo Base</h3>
          <div className="field-group">
            <label htmlFor="blk-start">Inicio (UTC)</label>
            <input
              id="blk-start"
              type="text"
              value={blockStartAt}
              onChange={(e) => setBlockStartAt(e.target.value)}
            />
          </div>
          <div className="field-group">
            <label htmlFor="blk-end">Fin (UTC)</label>
            <input
              id="blk-end"
              type="text"
              value={blockEndAt}
              onChange={(e) => setBlockEndAt(e.target.value)}
            />
          </div>
          <button type="submit" className="btn-secondary" data-testid="create-block-btn">
            Crear bloqueo
          </button>
        </form>
      </div>

      {blocks.length > 0 ? (
        <ul className="reservation-list" data-testid="console-blocks-list">
          {blocks.map((blk) => (
            <li key={blk.id} className="reservation-card">
              <div className="res-header">
                <span>
                  Bloqueo #{blk.id.slice(0, 8)} · {blk.active ? 'ACTIVO' : 'LIBERADO'}
                </span>
                {blk.active ? (
                  <button
                    type="button"
                    className="btn-danger"
                    onClick={() => void handleReleaseBlock(blk.id)}
                    data-testid={`release-block-${blk.id}`}
                  >
                    Liberar bloqueo
                  </button>
                ) : null}
              </div>
            </li>
          ))}
        </ul>
      ) : null}
    </section>
  );
}
