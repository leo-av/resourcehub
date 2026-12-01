import { useState, type FormEvent } from 'react';
import { resolveMessage } from '@resourcehub/shared-ui-contracts';
import { B } from '../../../business/B.ts';
import type { AppSession } from '../../../business/structs/AppSession.ts';
import { buildErrorAlert } from '../../base/ViewBase.ts';
import type { ViewAlert } from '../../structs/ViewAlert.ts';

export interface AppAuthViewProps {
  tenantHostLabel: string;
  onAuthenticated: (session: AppSession) => void;
}

export function AppAuthView({ tenantHostLabel, onAuthenticated }: AppAuthViewProps) {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setSubmitting(true);
    setAlert(null);
    try {
      const session = await B.auth.login({ email: email.trim(), password });
      onAuthenticated(session);
    } catch (err) {
      setAlert(buildErrorAlert(err));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <section className="card auth-card" aria-labelledby="app-auth-heading">
      <div className="eyebrow">Ámbito Cliente (AMB-01) · {tenantHostLabel}</div>
      <h2 id="app-auth-heading">{resolveMessage('app.auth.heading')}</h2>
      <p className="muted-text">
        Accede con tus credenciales de organización para explorar recursos y gestionar tus reservas.
      </p>

      {alert ? (
        <div className="alert alert-error" role="alert" data-testid="app-auth-error">
          <strong>Error {alert.code}:</strong> {alert.message}
          {alert.requestId ? <span className="req-id"> (ID: {alert.requestId})</span> : null}
        </div>
      ) : null}

      <form onSubmit={handleSubmit} className="stack-form" noValidate>
        <div className="field-group">
          <label htmlFor="app-login-email">{resolveMessage('app.auth.emailLabel')}</label>
          <input
            id="app-login-email"
            name="email"
            type="email"
            autoComplete="username"
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            placeholder="usuario@organizacion.es"
          />
        </div>

        <div className="field-group">
          <label htmlFor="app-login-password">{resolveMessage('app.auth.passwordLabel')}</label>
          <input
            id="app-login-password"
            name="password"
            type="password"
            autoComplete="current-password"
            required
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
        </div>

        <button type="submit" className="btn-primary" disabled={submitting} data-testid="app-login-submit">
          {submitting ? 'Accediendo…' : resolveMessage('app.auth.submit')}
        </button>
      </form>
    </section>
  );
}
