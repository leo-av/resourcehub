import { useState, type FormEvent } from 'react';
import { resolveMessage } from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import type { BackOfficeSession } from '../../../../business/structs/BackOfficeSession.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';

export interface ConsoleLoginViewProps {
  tenantHostLabel: string;
  onAuthenticated: (session: BackOfficeSession) => void;
}

export function ConsoleLoginView({ tenantHostLabel, onAuthenticated }: ConsoleLoginViewProps) {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setSubmitting(true);
    setAlert(null);
    try {
      const session = await B.consoleAuth.loginConsole({ email: email.trim(), password });
      onAuthenticated(session);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <section className="card auth-card" aria-labelledby="console-login-heading">
      <div className="eyebrow">Consola de Gestión (AMB-03) · {tenantHostLabel}</div>
      <h2 id="console-login-heading">{resolveMessage('backoffice.console.heading')}</h2>
      <p className="muted-text">
        Acceso reservado a Administradores (AD) y Gestores (MG) de la organización.
      </p>

      {alert ? (
        <div className="alert alert-error" role="alert" data-testid="console-auth-error">
          <strong>Error {alert.code}:</strong> {alert.message}
        </div>
      ) : null}

      <form onSubmit={handleSubmit} className="stack-form" noValidate>
        <div className="field-group">
          <label htmlFor="console-email">Correo de gestión</label>
          <input
            id="console-email"
            type="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            required
          />
        </div>

        <div className="field-group">
          <label htmlFor="console-password">Contraseña</label>
          <input
            id="console-password"
            type="password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
          />
        </div>

        <button
          type="submit"
          className="btn-primary"
          disabled={submitting}
          data-testid="console-login-submit"
        >
          {submitting ? 'Accediendo…' : 'Entrar en Consola'}
        </button>
      </form>
    </section>
  );
}
