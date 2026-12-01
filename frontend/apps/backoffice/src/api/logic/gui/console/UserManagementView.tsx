import { useState, type FormEvent } from 'react';
import {
  resolveMessage,
  type CatalogResource,
  type UserManagement,
  type UserRole,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';

export interface UserManagementViewProps {
  accessToken: string;
  actorRole: UserRole;
  users: UserManagement[];
  personResources: CatalogResource[];
  onRefresh: () => Promise<void>;
}

export function UserManagementView({
  accessToken,
  actorRole,
  users,
  personResources,
  onRefresh,
}: UserManagementViewProps) {
  const canMutate = B.consoleAuth.canMutateUsers(actorRole);
  const [role, setRole] = useState<UserRole>('EM');
  const [email, setEmail] = useState('');
  const [fullName, setFullName] = useState('');
  const [rawPassword, setRawPassword] = useState('Password123!');
  const [linkedPersonResourceId, setLinkedPersonResourceId] = useState('');
  const [alert, setAlert] = useState<ViewAlert | null>(null);
  const [busy, setBusy] = useState(false);

  async function handleCreateUser(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setBusy(true);
    setAlert(null);
    try {
      await B.consoleCatalog.createUser(accessToken, actorRole, {
        role,
        email: email.trim(),
        fullName: fullName.trim(),
        rawPassword,
        linkedPersonResourceId: linkedPersonResourceId || undefined,
      });
      setEmail('');
      setFullName('');
      setAlert({ kind: 'success', message: 'Usuario creado correctamente en PII Vault.' });
      await onRefresh();
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleLinkPerson(userId: string, resourceId: string): Promise<void> {
    setBusy(true);
    setAlert(null);
    try {
      await B.consoleCatalog.patchUser(accessToken, actorRole, userId, {
        linkedPersonResourceId: resourceId || undefined,
        clearPersonLink: !resourceId,
      });
      setAlert({ kind: 'success', message: 'Vínculo PERSON actualizado.' });
      await onRefresh();
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card" aria-labelledby="console-users-heading">
      <div className="section-header">
        <div>
          <h2 id="console-users-heading">{resolveMessage('backoffice.console.usersHeading')}</h2>
          <p className="muted-text">Rol activo: {actorRole}</p>
        </div>
        <button type="button" className="btn-secondary" onClick={() => void onRefresh()}>
          {resolveMessage('common.actions.refresh')}
        </button>
      </div>

      {!canMutate ? (
        <div className="alert scope-banner" role="status" data-testid="console-readonly-notice">
          {resolveMessage('backoffice.console.readOnlyNotice')}
        </div>
      ) : null}

      {alert ? (
        <div
          className={`alert ${alert.kind === 'error' ? 'alert-error' : 'alert-success'}`}
          role="alert"
          data-testid="console-users-alert"
        >
          {alert.code ? <strong>Error {alert.code}: </strong> : null}
          {alert.message}
        </div>
      ) : null}

      {canMutate ? (
        <form onSubmit={handleCreateUser} className="inline-form card-subpanel" data-testid="console-create-user-form">
          <div className="field-group">
            <label htmlFor="cu-role">Rol</label>
            <select id="cu-role" value={role} onChange={(e) => setRole(e.target.value as UserRole)}>
              <option value="US">US (Usuario Final)</option>
              <option value="EM">EM (Profesional)</option>
              <option value="MG">MG (Gestor)</option>
              <option value="AD">AD (Administrador)</option>
            </select>
          </div>
          <div className="field-group">
            <label htmlFor="cu-name">Nombre completo</label>
            <input
              id="cu-name"
              type="text"
              value={fullName}
              onChange={(e) => setFullName(e.target.value)}
              required
              data-testid="create-user-fullname"
            />
          </div>
          <div className="field-group">
            <label htmlFor="cu-email">Email</label>
            <input
              id="cu-email"
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              required
              data-testid="create-user-email"
            />
          </div>
          <div className="field-group">
            <label htmlFor="cu-person">Recurso PERSON vinculado</label>
            <select
              id="cu-person"
              value={linkedPersonResourceId}
              onChange={(e) => setLinkedPersonResourceId(e.target.value)}
            >
              <option value="">Sin vínculo</option>
              {personResources.map((pr) => (
                <option key={pr.id} value={pr.id}>
                  {pr.name} ({pr.code})
                </option>
              ))}
            </select>
          </div>
          <div className="field-group">
            <label htmlFor="cu-pass">Contraseña inicial</label>
            <input
              id="cu-pass"
              type="password"
              value={rawPassword}
              onChange={(e) => setRawPassword(e.target.value)}
              required
            />
          </div>
          <button type="submit" className="btn-primary" disabled={busy} data-testid="create-user-submit">
            Crear usuario
          </button>
        </form>
      ) : null}

      <table className="data-table" data-testid="console-users-table">
        <thead>
          <tr>
            <th>Nombre</th>
            <th>Email</th>
            <th>Rol</th>
            <th>Estado</th>
            <th>Vínculo PERSON</th>
          </tr>
        </thead>
        <tbody>
          {users.map((u) => (
            <tr key={u.id} data-testid={`user-row-${u.email}`}>
              <td>{u.fullName}</td>
              <td>{u.email}</td>
              <td>
                <span className="code-chip">{u.role}</span>
              </td>
              <td>{u.status}</td>
              <td>
                {canMutate ? (
                  <select
                    aria-label={`Vínculo PERSON para ${u.fullName}`}
                    value={u.linkedPersonResourceId ?? ''}
                    disabled={busy}
                    onChange={(e) => void handleLinkPerson(u.id, e.target.value)}
                    data-testid={`link-person-select-${u.email}`}
                  >
                    <option value="">Sin vínculo</option>
                    {personResources.map((pr) => (
                      <option key={pr.id} value={pr.id}>
                        {pr.name}
                      </option>
                    ))}
                  </select>
                ) : (
                  <span>{u.linkedPersonResourceId ?? '—'}</span>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
