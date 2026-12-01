import { useEffect, useState, type FormEvent } from 'react';
import { resolveMessage, type AuditLogEntry } from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';
import { formatIsoUtcCompact } from '../../../utils/AccessibilityUtils.ts';

export interface AuditLogExplorerViewProps {
  accessToken: string;
}

export function AuditLogExplorerView({ accessToken }: AuditLogExplorerViewProps) {
  const [operationCode, setOperationCode] = useState('');
  const [entries, setEntries] = useState<AuditLogEntry[]>([]);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function loadAudit(filterCode: string): Promise<void> {
    setAlert(null);
    try {
      const page = await B.consoleAudit.listAuditLogs(
        accessToken,
        filterCode.trim() || undefined,
        1,
        50
      );
      setEntries(page.items);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    }
  }

  useEffect(() => {
    void loadAudit('');
  }, [accessToken]);

  function handleFilterSubmit(event: FormEvent<HTMLFormElement>): void {
    event.preventDefault();
    void loadAudit(operationCode);
  }

  return (
    <section className="card" aria-labelledby="audit-explorer-heading">
      <div className="section-header">
        <div>
          <h2 id="audit-explorer-heading">{resolveMessage('backoffice.console.auditHeading')}</h2>
          <p className="muted-text">Pista de auditoría sin PII persistida, hidratada al vuelo.</p>
        </div>

        <form onSubmit={handleFilterSubmit} className="inline-form">
          <div className="field-group">
            <label htmlFor="audit-op-filter">Filtrar por operación</label>
            <input
              id="audit-op-filter"
              type="text"
              placeholder="RESERVATION_CREATE…"
              value={operationCode}
              onChange={(e) => setOperationCode(e.target.value)}
              data-testid="audit-filter-input"
            />
          </div>
          <button type="submit" className="btn-secondary" data-testid="audit-filter-btn">
            Filtrar
          </button>
        </form>
      </div>

      {alert ? (
        <div className="alert alert-error" role="alert">
          {alert.message}
        </div>
      ) : null}

      <table className="data-table" data-testid="audit-logs-table">
        <thead>
          <tr>
            <th>Fecha</th>
            <th>Operación</th>
            <th>Resultado</th>
            <th>Solicitante</th>
            <th>Request ID</th>
          </tr>
        </thead>
        <tbody>
          {entries.map((entry) => (
            <tr key={entry.id}>
              <td>{formatIsoUtcCompact(entry.occurredAt)}</td>
              <td>
                <code>{entry.operationCode}</code>
              </td>
              <td>
                <span className="code-chip">{entry.outcome}</span>
              </td>
              <td>{entry.requesterSummary?.displayName ?? entry.actorType}</td>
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
