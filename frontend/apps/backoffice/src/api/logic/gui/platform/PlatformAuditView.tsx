import { useEffect, useState } from 'react';
import { resolveMessage, type PlatformAuditEntry } from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';
import { formatIsoUtcCompact } from '../../../utils/AccessibilityUtils.ts';

export interface PlatformAuditViewProps {
  accessToken: string;
}

export function PlatformAuditView({ accessToken }: PlatformAuditViewProps) {
  const [entries, setEntries] = useState<PlatformAuditEntry[]>([]);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function loadAudit(): Promise<void> {
    setAlert(null);
    try {
      const page = await B.platformAdmin.listAuditLogs(accessToken, 1, 50);
      setEntries(page.items);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    }
  }

  useEffect(() => {
    void loadAudit();
  }, [accessToken]);

  return (
    <section className="card" aria-labelledby="platform-audit-heading">
      <div className="section-header">
        <div>
          <h2 id="platform-audit-heading">{resolveMessage('backoffice.platform.auditHeading')}</h2>
          <p className="muted-text">
            Registro global del plano de plataforma sin datos personales persistidos.
          </p>
        </div>
        <button
          type="button"
          className="btn-secondary"
          onClick={() => void loadAudit()}
          data-testid="platform-audit-refresh"
        >
          {resolveMessage('common.actions.refresh')}
        </button>
      </div>

      {alert ? (
        <div className="alert alert-error" role="alert">
          <strong>Error {alert.code}:</strong> {alert.message}
        </div>
      ) : null}

      <table className="data-table" data-testid="platform-audit-table">
        <thead>
          <tr>
            <th>Fecha</th>
            <th>Operación</th>
            <th>Resultado</th>
            <th>Org. Objetivo</th>
            <th>Correlation ID</th>
          </tr>
        </thead>
        <tbody>
          {entries.map((entry) => (
            <tr key={entry.id}>
              <td>{formatIsoUtcCompact(entry.occurredAt)}</td>
              <td>
                <code>{entry.operationCode}</code>
              </td>
              <td>{entry.outcome}</td>
              <td>{entry.targetOrganizationId ?? '—'}</td>
              <td>
                <code>{entry.correlationId}</code>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
