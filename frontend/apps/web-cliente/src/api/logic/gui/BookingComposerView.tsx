import { useState, type FormEvent } from 'react';
import {
  resolveMessage,
  type CatalogResource,
  type Reservation,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../business/B.ts';
import { AppClientException } from '../../../business/structs/AppClientException.ts';
import type { BookingDraftLine } from '../../../business/structs/BookingDraftLine.ts';
import { buildErrorAlert } from '../../base/ViewBase.ts';
import type { ViewAlert } from '../../structs/ViewAlert.ts';

export interface BookingComposerViewProps {
  accessToken: string;
  resources: CatalogResource[];
  lines: BookingDraftLine[];
  onChangeLines: (next: BookingDraftLine[]) => void;
  onBookingCreated: (created: Reservation) => void;
}

export function BookingComposerView({
  accessToken,
  resources,
  lines,
  onChangeLines,
  onBookingCreated,
}: BookingComposerViewProps) {
  const [submitting, setSubmitting] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});

  function addLine(): void {
    const fallbackResourceId = resources[0]?.id ?? '';
    onChangeLines([
      ...lines,
      {
        resourceId: fallbackResourceId,
        startAt: '2026-12-10T10:00:00Z',
        endAt: '2026-12-10T11:00:00Z',
        requestedUnits: 1,
      },
    ]);
  }

  function updateLine(index: number, patch: Partial<BookingDraftLine>): void {
    onChangeLines(lines.map((line, i) => (i === index ? { ...line, ...patch } : line)));
  }

  function removeLine(index: number): void {
    onChangeLines(lines.filter((_, i) => i !== index));
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setSubmitting(true);
    setAlert(null);
    setFieldErrors({});
    try {
      const created = await B.booking.createCompositeBooking(accessToken, lines);
      setAlert({
        kind: 'success',
        message: `${resolveMessage('app.composer.success')} ID: ${created.id}`,
      });
      onBookingCreated(created);
    } catch (err) {
      if (err instanceof AppClientException) {
        setFieldErrors(err.fieldErrors);
      }
      setAlert(buildErrorAlert(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <section className="card" aria-labelledby="booking-composer-heading">
      <div className="section-header">
        <div>
          <h2 id="booking-composer-heading">{resolveMessage('app.composer.heading')}</h2>
          <p className="muted-text">{resolveMessage('app.composer.holderNotice')}</p>
        </div>
        <button
          type="button"
          className="btn-secondary"
          onClick={addLine}
          data-testid="composer-add-line"
        >
          {resolveMessage('app.composer.addLine')}
        </button>
      </div>

      {alert ? (
        <div
          className={`alert ${alert.kind === 'error' ? 'alert-error' : 'alert-success'}`}
          role="alert"
          data-testid="composer-alert"
        >
          {alert.code ? <strong>Código {alert.code}: </strong> : null}
          {alert.message}
          {alert.requestId ? <span className="req-id"> (ID: {alert.requestId})</span> : null}
        </div>
      ) : null}

      <form onSubmit={handleSubmit} className="stack-form" noValidate>
        {lines.map((line, index) => {
          const resErr = fieldErrors[`lines[${index}].resourceId`];
          const startErr = fieldErrors[`lines[${index}].startAt`];
          const endErr = fieldErrors[`lines[${index}].endAt`];
          const unitsErr = fieldErrors[`lines[${index}].requestedUnits`];
          return (
            <fieldset key={index} className="line-fieldset" data-testid={`composer-line-${index}`}>
              <legend>Línea {index + 1}</legend>
              <div className="line-grid">
                <div className="field-group">
                  <label htmlFor={`line-${index}-resource`}>Recurso</label>
                  <select
                    id={`line-${index}-resource`}
                    value={line.resourceId}
                    aria-invalid={Boolean(resErr)}
                    aria-describedby={resErr ? `line-${index}-res-err` : undefined}
                    onChange={(e) =>
                      updateLine(index, {
                        resourceId: e.target.value,
                        maxSelectableUnits: undefined,
                      })
                    }
                    data-testid={`composer-line-${index}-resource`}
                  >
                    <option value="">Selecciona un recurso…</option>
                    {resources.map((r) => (
                      <option key={r.id} value={r.id}>
                        {r.name} ({r.code})
                      </option>
                    ))}
                  </select>
                  {resErr ? (
                    <span id={`line-${index}-res-err`} className="field-error" data-testid={`line-${index}-res-err`}>
                      {resErr}
                    </span>
                  ) : null}
                </div>

                <div className="field-group">
                  <label htmlFor={`line-${index}-start`}>Inicio (UTC)</label>
                  <input
                    id={`line-${index}-start`}
                    type="text"
                    value={line.startAt}
                    aria-invalid={Boolean(startErr)}
                    aria-describedby={startErr ? `line-${index}-start-err` : undefined}
                    onChange={(e) => updateLine(index, { startAt: e.target.value })}
                    data-testid={`composer-line-${index}-start`}
                  />
                  {startErr ? (
                    <span id={`line-${index}-start-err`} className="field-error" data-testid={`line-${index}-start-err`}>
                      {startErr}
                    </span>
                  ) : null}
                </div>

                <div className="field-group">
                  <label htmlFor={`line-${index}-end`}>Fin (UTC)</label>
                  <input
                    id={`line-${index}-end`}
                    type="text"
                    value={line.endAt}
                    aria-invalid={Boolean(endErr)}
                    aria-describedby={endErr ? `line-${index}-end-err` : undefined}
                    onChange={(e) => updateLine(index, { endAt: e.target.value })}
                    data-testid={`composer-line-${index}-end`}
                  />
                  {endErr ? (
                    <span id={`line-${index}-end-err`} className="field-error" data-testid={`line-${index}-end-err`}>
                      {endErr}
                    </span>
                  ) : null}
                </div>

                <div className="field-group">
                  <label htmlFor={`line-${index}-units`}>{resolveMessage('app.capacity.unitsLabel')}</label>
                  <input
                    id={`line-${index}-units`}
                    type="number"
                    min={1}
                    max={line.maxSelectableUnits}
                    step={1}
                    value={line.requestedUnits}
                    aria-invalid={Boolean(unitsErr)}
                    aria-describedby={unitsErr ? `line-${index}-units-err` : undefined}
                    onChange={(e) => updateLine(index, { requestedUnits: Number(e.target.value) })}
                    data-testid={`composer-line-${index}-units`}
                  />
                  {unitsErr ? (
                    <span id={`line-${index}-units-err`} className="field-error" data-testid={`line-${index}-units-err`}>
                      {unitsErr}
                    </span>
                  ) : null}
                </div>

                <div className="line-remove-col">
                  <button
                    type="button"
                    className="btn-ghost"
                    onClick={() => removeLine(index)}
                    disabled={lines.length <= 1}
                    data-testid={`composer-remove-line-${index}`}
                  >
                    {resolveMessage('app.composer.removeLine')}
                  </button>
                </div>
              </div>
            </fieldset>
          );
        })}

        <button
          type="submit"
          className="btn-primary"
          disabled={submitting}
          data-testid="composer-submit"
        >
          {submitting ? 'Confirmando…' : resolveMessage('app.composer.submit')}
        </button>
      </form>
    </section>
  );
}
