import { useState, type FormEvent } from 'react';
import { resolveMessage } from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import type { PlatformSession } from '../../../../business/structs/PlatformSession.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';

export interface PlatformLoginViewProps {
  hostLabel: string;
  onAuthenticated: (session: PlatformSession) => void;
}

export function PlatformLoginView({ hostLabel, onAuthenticated }: PlatformLoginViewProps) {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setSubmitting(true);
    setAlert(null);
    try {
      const session = await B.platformAdmin.login(
        email.trim(),
        password,
        typeof window !== 'undefined' ? window.location.hostname : hostLabel
      );
      onAuthenticated(session);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <section className="card auth-card" aria-labelledby="platform-login-heading">
      <div className="eyebrow">Plano de Plataforma (ACT-PA) · {hostLabel}</div>
      <h2 id="platform-login-heading">{resolveMessage('backoffice.platform.heading')}</h2>
      <p className="muted-text">
        Acceso exclusivo para administración de organizaciones, aprovisionamiento multi-tenant y auditoría global.
      </p>

      {alert ? (
        <div className="alert alert-error" role="alert" data-testid="platform-auth-error">
          <strong>Error {alert.code}:</strong> {alert.message}
        </div>
      ) : null}

      <form onSubmit={handleSubmit} className="stack-form" noValidate>
        <div className="field-group">
          <label htmlFor="platform-email">Correo de plataforma (ACT-PA)</label>
          <input
            id="platform-email"
            type="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            required
            data-testid="platform-email-input"
          />
        </div>

        <div className="field-group">
          <label htmlFor="platform-password">Contraseña de plataforma</label>
          <input
            id="platform-password"
            type="password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            required
            data-testid="platform-password-input"
          />
        </div>

        <button
          type="submit"
          className="btn-primary"
          disabled={submitting}
          data-testid="platform-login-submit"
        >
          {submitting ? 'Accediendo…' : 'Entrar al Plano de Plataforma'}
        </button>
      </form>
    </section>
  );
}
