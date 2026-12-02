import { useEffect, useState, type FormEvent } from 'react';
import {
  resolveMessage,
  type OrganizationSettings,
  type UserRole,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { canMutateOrganizationSettings } from '../../../../business/utils/RoleGuardUtils.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';
import { formatIsoUtcCompact } from '../../../utils/AccessibilityUtils.ts';

export interface OrganizationSettingsViewProps {
  accessToken: string;
  actorRole: UserRole;
  settings: OrganizationSettings | null;
  onUpdated: (updated: OrganizationSettings) => void;
}

export function OrganizationSettingsView({
  accessToken,
  actorRole,
  settings,
  onUpdated,
}: OrganizationSettingsViewProps) {
  const canWrite = canMutateOrganizationSettings(actorRole);
  const [timeZoneId, setTimeZoneId] = useState(settings?.timeZoneId ?? 'Europe/Madrid');
  const [defaultCurrencyCode, setDefaultCurrencyCode] = useState(
    settings?.defaultCurrencyCode ?? 'EUR'
  );
  const [maxResourceDepth, setMaxResourceDepth] = useState(settings?.maxResourceDepth ?? 3);
  const [seriesMaxHorizonDays, setSeriesMaxHorizonDays] = useState(
    settings?.seriesMaxHorizonDays ?? 90
  );
  const [seriesMaxOccurrences, setSeriesMaxOccurrences] = useState(
    settings?.seriesMaxOccurrences ?? 20
  );
  const [waitlistMaxEntries, setWaitlistMaxEntries] = useState(
    settings?.waitlistMaxEntries ?? 10
  );
  const [waitlistOfferWindowMinutes, setWaitlistOfferWindowMinutes] = useState(
    settings?.waitlistOfferWindowMinutes ?? 30
  );
  const [approvalExpirationWindowHours, setApprovalExpirationWindowHours] = useState(
    settings?.approvalExpirationWindowHours ?? 24
  );
  const [attendanceAutoCompleteWindowHours, setAttendanceAutoCompleteWindowHours] = useState(
    settings?.attendanceAutoCompleteWindowHours ?? 12
  );
  const [allowStandardUserSpaceBooking, setAllowStandardUserSpaceBooking] = useState(
    settings?.allowStandardUserSpaceBooking ?? true
  );
  const [submitting, setSubmitting] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);
  const [successMsg, setSuccessMsg] = useState<string | null>(null);

  useEffect(() => {
    if (!settings) return;
    setTimeZoneId(settings.timeZoneId);
    setDefaultCurrencyCode(settings.defaultCurrencyCode);
    setMaxResourceDepth(settings.maxResourceDepth);
    setSeriesMaxHorizonDays(settings.seriesMaxHorizonDays);
    setSeriesMaxOccurrences(settings.seriesMaxOccurrences);
    setWaitlistMaxEntries(settings.waitlistMaxEntries);
    setWaitlistOfferWindowMinutes(settings.waitlistOfferWindowMinutes);
    setApprovalExpirationWindowHours(settings.approvalExpirationWindowHours);
    setAttendanceAutoCompleteWindowHours(settings.attendanceAutoCompleteWindowHours);
    setAllowStandardUserSpaceBooking(settings.allowStandardUserSpaceBooking);
  }, [settings]);

  async function handleSubmit(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setSubmitting(true);
    setAlert(null);
    setSuccessMsg(null);
    try {
      const updated = await B.organizationSettings.saveSettings(accessToken, actorRole, {
        timeZoneId,
        defaultCurrencyCode,
        maxResourceDepth,
        seriesMaxHorizonDays,
        seriesMaxOccurrences,
        waitlistMaxEntries,
        waitlistOfferWindowMinutes,
        approvalExpirationWindowHours,
        attendanceAutoCompleteWindowHours,
        allowStandardUserSpaceBooking,
      });
      setSuccessMsg('Parámetros operativos guardados correctamente.');
      onUpdated(updated);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <section className="card" aria-labelledby="org-settings-heading">
      <div className="section-header">
        <div>
          <h2 id="org-settings-heading">{resolveMessage('backoffice.console.settingsHeading')}</h2>
          <p className="muted-text">
            {settings
              ? `Última actualización: ${formatIsoUtcCompact(settings.updatedAt)}`
              : 'Cargando parámetros operativos de la organización…'}
          </p>
        </div>
      </div>

      {!canWrite ? (
        <div className="alert" role="status" data-testid="settings-readonly-notice">
          {resolveMessage('backoffice.console.settingsReadOnlyNotice')}
        </div>
      ) : null}

      {alert ? (
        <div className="alert alert-error" role="alert" data-testid="settings-error-alert">
          <strong>Error {alert.code}:</strong> {alert.message}
        </div>
      ) : null}

      {successMsg ? (
        <div className="alert alert-success" role="status" data-testid="settings-success-alert">
          {successMsg}
        </div>
      ) : null}

      <form onSubmit={handleSubmit} className="stack-form" data-testid="org-settings-form" noValidate>
        <div className="field-group">
          <label htmlFor="settings-timezone">Zona horaria IANA</label>
          <input
            id="settings-timezone"
            type="text"
            value={timeZoneId}
            disabled={!canWrite}
            onChange={(e) => setTimeZoneId(e.target.value)}
            data-testid="settings-timezone-input"
          />
        </div>

        <div className="field-group">
          <label htmlFor="settings-currency">Moneda por defecto (ISO-4217)</label>
          <input
            id="settings-currency"
            type="text"
            value={defaultCurrencyCode}
            disabled={!canWrite}
            onChange={(e) => setDefaultCurrencyCode(e.target.value)}
            data-testid="settings-currency-input"
          />
        </div>

        <div className="field-group">
          <label htmlFor="settings-max-depth">Profundidad máxima de recursos</label>
          <input
            id="settings-max-depth"
            type="number"
            min={1}
            value={maxResourceDepth}
            disabled={!canWrite}
            onChange={(e) => setMaxResourceDepth(Number(e.target.value))}
            data-testid="settings-max-depth-input"
          />
        </div>

        <div className="field-group">
          <label htmlFor="settings-series-horizon">Horizonte máximo de series (días)</label>
          <input
            id="settings-series-horizon"
            type="number"
            min={1}
            value={seriesMaxHorizonDays}
            disabled={!canWrite}
            onChange={(e) => setSeriesMaxHorizonDays(Number(e.target.value))}
            data-testid="settings-series-horizon-input"
          />
        </div>

        <div className="field-group">
          <label htmlFor="settings-series-occurrences">Ocurrencias máximas por serie</label>
          <input
            id="settings-series-occurrences"
            type="number"
            min={1}
            value={seriesMaxOccurrences}
            disabled={!canWrite}
            onChange={(e) => setSeriesMaxOccurrences(Number(e.target.value))}
            data-testid="settings-series-occurrences-input"
          />
        </div>

        <div className="field-group">
          <label htmlFor="settings-waitlist-max">Máximo de entradas en lista de espera</label>
          <input
            id="settings-waitlist-max"
            type="number"
            min={0}
            value={waitlistMaxEntries}
            disabled={!canWrite}
            onChange={(e) => setWaitlistMaxEntries(Number(e.target.value))}
            data-testid="settings-waitlist-max-input"
          />
        </div>

        <div className="field-group">
          <label htmlFor="settings-waitlist-window">Ventana de oferta lista de espera (min)</label>
          <input
            id="settings-waitlist-window"
            type="number"
            min={1}
            value={waitlistOfferWindowMinutes}
            disabled={!canWrite}
            onChange={(e) => setWaitlistOfferWindowMinutes(Number(e.target.value))}
            data-testid="settings-waitlist-window-input"
          />
        </div>

        <div className="field-group">
          <label htmlFor="settings-approval-window">Ventana de expiración de aprobaciones (h)</label>
          <input
            id="settings-approval-window"
            type="number"
            min={1}
            value={approvalExpirationWindowHours}
            disabled={!canWrite}
            onChange={(e) => setApprovalExpirationWindowHours(Number(e.target.value))}
            data-testid="settings-approval-window-input"
          />
        </div>

        <div className="field-group">
          <label htmlFor="settings-attendance-window">Ventana autocompletado de asistencia (h)</label>
          <input
            id="settings-attendance-window"
            type="number"
            min={1}
            value={attendanceAutoCompleteWindowHours}
            disabled={!canWrite}
            onChange={(e) => setAttendanceAutoCompleteWindowHours(Number(e.target.value))}
            data-testid="settings-attendance-window-input"
          />
        </div>

        <div className="field-group">
          <label htmlFor="settings-allow-space">
            <input
              id="settings-allow-space"
              type="checkbox"
              checked={allowStandardUserSpaceBooking}
              disabled={!canWrite}
              onChange={(e) => setAllowStandardUserSpaceBooking(e.target.checked)}
              data-testid="settings-allow-space-checkbox"
            />{' '}
            Permitir reserva de espacios por personas usuarias estándar (US)
          </label>
        </div>

        <button
          type="submit"
          className="btn-primary"
          disabled={!canWrite || submitting}
          data-testid="settings-save-btn"
        >
          {submitting ? 'Guardando…' : resolveMessage('common.actions.save')}
        </button>
      </form>
    </section>
  );
}
