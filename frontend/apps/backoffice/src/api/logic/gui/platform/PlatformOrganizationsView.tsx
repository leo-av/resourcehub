import { useEffect, useState, type FormEvent } from 'react';
import {
  resolveMessage,
  type PlatformOrganization,
  type PlatformOrganizationDetail,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';
import { ProvisioningStepperView } from './ProvisioningStepperView.tsx';

export interface PlatformOrganizationsViewProps {
  accessToken: string;
}

export function PlatformOrganizationsView({ accessToken }: PlatformOrganizationsViewProps) {
  const [organizations, setOrganizations] = useState<PlatformOrganization[]>([]);
  const [selectedDetail, setSelectedDetail] = useState<PlatformOrganizationDetail | null>(null);
  const [slug, setSlug] = useState('');
  const [name, setName] = useState('');
  const [initialTimeZoneId, setInitialTimeZoneId] = useState('Europe/Madrid');
  const [initialAdminAddress, setInitialAdminAddress] = useState('');
  const [initialAdminDisplayName, setInitialAdminDisplayName] = useState('');
  const [initialAdminSecret, setInitialAdminSecret] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  async function loadOrganizations(): Promise<void> {
    try {
      const page = await B.platformAdmin.listOrganizations(accessToken, 1, 50);
      setOrganizations(page.items);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    }
  }

  useEffect(() => {
    void loadOrganizations();
  }, [accessToken]);

  async function handleCreateSubmit(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setSubmitting(true);
    setAlert(null);
    setNotice(null);
    try {
      const detail = await B.platformAdmin.createOrganization(accessToken, {
        slug,
        name,
        initialTimeZoneId,
        initialAdminAddress,
        initialAdminDisplayName,
        initialAdminSecret,
      });
      setSelectedDetail(detail);
      setSlug('');
      setName('');
      setInitialAdminAddress('');
      setInitialAdminDisplayName('');
      setInitialAdminSecret('');
      setNotice(
        `Organización ${detail.organization.slug} registrada en estado ${detail.organization.status}.`
      );
      await loadOrganizations();
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setSubmitting(false);
    }
  }

  async function handleInspect(orgId: string): Promise<void> {
    setAlert(null);
    try {
      const detail = await B.platformAdmin.getOrganization(accessToken, orgId);
      setSelectedDetail(detail);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    }
  }

  async function handleLifecycleAction(
    action: 'suspend' | 'reactivate' | 'archive',
    org: PlatformOrganization
  ): Promise<void> {
    setAlert(null);
    setNotice(null);
    try {
      let updated: PlatformOrganization;
      if (action === 'suspend') {
        updated = await B.platformAdmin.suspendOrganization(accessToken, org.id);
      } else if (action === 'reactivate') {
        updated = await B.platformAdmin.reactivateOrganization(accessToken, org.id);
      } else {
        updated = await B.platformAdmin.archiveOrganization(accessToken, org.id);
      }
      setNotice(`Organización ${updated.slug} actualizada a estado ${updated.status}.`);
      await loadOrganizations();
      if (selectedDetail?.organization.id === updated.id) {
        const refreshed = await B.platformAdmin.getOrganization(accessToken, updated.id);
        setSelectedDetail(refreshed);
      }
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    }
  }

  async function handleDetailUpdated(detail: PlatformOrganizationDetail): Promise<void> {
    setSelectedDetail(detail);
    setNotice(
      `Aprovisionamiento de ${detail.organization.slug} actualizado a estado ${detail.organization.status}.`
    );
    await loadOrganizations();
  }

  return (
    <div className="stack-form">
      <section className="card" aria-labelledby="platform-orgs-heading">
        <div className="section-header">
          <div>
            <h2 id="platform-orgs-heading">{resolveMessage('backoffice.platform.orgsHeading')}</h2>
            <p className="muted-text">
              Alta, recuperación idempotente de aprovisionamiento y ciclo de vida (SUSPEND / REACTIVATE / ARCHIVE).
            </p>
          </div>
          <button
            type="button"
            className="btn-secondary"
            onClick={() => void loadOrganizations()}
            data-testid="platform-orgs-refresh"
          >
            {resolveMessage('common.actions.refresh')}
          </button>
        </div>

        {alert ? (
          <div className="alert alert-error" role="alert" data-testid="platform-orgs-error">
            <strong>Error {alert.code}:</strong> {alert.message}
          </div>
        ) : null}

        {notice ? (
          <div className="alert alert-success" role="status" data-testid="platform-orgs-notice">
            {notice}
          </div>
        ) : null}

        <form
          onSubmit={handleCreateSubmit}
          className="stack-form"
          data-testid="platform-create-org-form"
          noValidate
        >
          <div className="field-group">
            <label htmlFor="org-slug">Slug multi-tenant</label>
            <input
              id="org-slug"
              type="text"
              placeholder="org-gamma"
              value={slug}
              onChange={(e) => setSlug(e.target.value)}
              data-testid="platform-org-slug-input"
            />
          </div>

          <div className="field-group">
            <label htmlFor="org-name">Nombre de la organización</label>
            <input
              id="org-name"
              type="text"
              placeholder="Clínica Gamma"
              value={name}
              onChange={(e) => setName(e.target.value)}
              data-testid="platform-org-name-input"
            />
          </div>

          <div className="field-group">
            <label htmlFor="org-tz">Zona horaria inicial (IANA)</label>
            <input
              id="org-tz"
              type="text"
              value={initialTimeZoneId}
              onChange={(e) => setInitialTimeZoneId(e.target.value)}
              data-testid="platform-org-tz-input"
            />
          </div>

          <div className="field-group">
            <label htmlFor="org-admin-address">Correo admin inicial (ACT-AD)</label>
            <input
              id="org-admin-address"
              type="email"
              value={initialAdminAddress}
              onChange={(e) => setInitialAdminAddress(e.target.value)}
              data-testid="platform-org-admin-email-input"
            />
          </div>

          <div className="field-group">
            <label htmlFor="org-admin-display">Nombre visible admin inicial</label>
            <input
              id="org-admin-display"
              type="text"
              value={initialAdminDisplayName}
              onChange={(e) => setInitialAdminDisplayName(e.target.value)}
              data-testid="platform-org-admin-name-input"
            />
          </div>

          <div className="field-group">
            <label htmlFor="org-admin-secret">Contraseña inicial admin (mín. 8)</label>
            <input
              id="org-admin-secret"
              type="password"
              value={initialAdminSecret}
              onChange={(e) => setInitialAdminSecret(e.target.value)}
              data-testid="platform-org-admin-secret-input"
            />
          </div>

          <button
            type="submit"
            className="btn-primary"
            disabled={submitting}
            data-testid="platform-create-org-submit"
          >
            {submitting ? 'Aprovisionando…' : 'Crear y aprovisionar organización'}
          </button>
        </form>

        <table className="data-table" data-testid="platform-orgs-table">
          <thead>
            <tr>
              <th>Slug</th>
              <th>Nombre</th>
              <th>Estado</th>
              <th>Zona horaria</th>
              <th>Acciones</th>
            </tr>
          </thead>
          <tbody>
            {organizations.map((org) => (
              <tr key={org.id} data-testid={`platform-org-row-${org.slug}`}>
                <td>
                  <code>{org.slug}</code>
                </td>
                <td>{org.name}</td>
                <td>
                  <span className="badge" data-testid={`org-status-${org.slug}`}>
                    {org.status}
                  </span>
                </td>
                <td>{org.initialTimeZoneId}</td>
                <td className="inline-form">
                  <button
                    type="button"
                    className="btn-secondary"
                    onClick={() => void handleInspect(org.id)}
                    data-testid={`org-detail-${org.slug}`}
                  >
                    Detalle
                  </button>
                  {org.status === 'ACTIVE' ? (
                    <button
                      type="button"
                      className="btn-secondary"
                      onClick={() => void handleLifecycleAction('suspend', org)}
                      data-testid={`org-suspend-${org.slug}`}
                    >
                      Suspender
                    </button>
                  ) : null}
                  {org.status === 'SUSPENDED' ? (
                    <button
                      type="button"
                      className="btn-secondary"
                      onClick={() => void handleLifecycleAction('reactivate', org)}
                      data-testid={`org-reactivate-${org.slug}`}
                    >
                      Reactivar
                    </button>
                  ) : null}
                  {org.status !== 'ARCHIVED' ? (
                    <button
                      type="button"
                      className="btn-secondary"
                      onClick={() => void handleLifecycleAction('archive', org)}
                      data-testid={`org-archive-${org.slug}`}
                    >
                      Archivar
                    </button>
                  ) : null}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>

      {selectedDetail ? (
        <ProvisioningStepperView
          accessToken={accessToken}
          detail={selectedDetail}
          onDetailUpdated={(updated) => void handleDetailUpdated(updated)}
        />
      ) : null}
    </div>
  );
}
