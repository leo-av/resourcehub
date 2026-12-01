import { useState, type FormEvent } from 'react';
import { resolveMessage } from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import type { BackOfficeSession } from '../../../../business/structs/BackOfficeSession.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';

export interface WorkspaceLoginViewProps {
  tenantHostLabel: string;
  onAuthenticated: (session: BackOfficeSession) => void;
}

export function WorkspaceLoginView({ tenantHostLabel, onAuthenticated }: WorkspaceLoginViewProps) {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setSubmitting(true);
    setAlert(null);
    try {
      const session = await B.workspaceAgenda.loginWorkspace({ email: email.trim(), password });
      onAuthenticated(session);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <section className="card auth-card" aria-labelledby="ws-login-heading">
      <div className="eyebrow">Ámbito Profesional (AMB-02) · {tenantHostLabel}</div>
      <h2 id="ws-login-heading">{resolveMessage('backoffice.workspace.heading')}</h2>
      <p className="muted-text">{resolveMessage('backoffice.workspace.restrictedConsoleNotice')}</p>

      {alert ? (
        <div className="alert alert-error" role="alert" data-testid="workspace-auth-error">
          <strong>Error {alert.code}:</strong> {alert.message}
        </div>
      ) : null}

      <form onSubmit={handleSubmit} className="stack-form" noValidate>
        <div className="field-group">
          <label htmlFor="ws-email">Correo profesional</label>
          <input
            id="ws-email"
            type="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            required
          />
        </div>

        <div className="field-group">
          <label htmlFor="ws-password">Contraseña</label>
          <input
            id="ws-password"
            type="password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
          />
        </div>

        <button type="submit" className="btn-primary" disabled={submitting} data-testid="ws-login-submit">
          {submitting ? 'Accediendo…' : 'Entrar en Workspace'}
        </button>
      </form>
    </section>
  );
}
