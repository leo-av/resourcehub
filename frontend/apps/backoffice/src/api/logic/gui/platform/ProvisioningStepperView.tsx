import { useState } from 'react';
import {
  resolveMessage,
  type PlatformOrganizationDetail,
  type ProvisioningStepCode,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';
import { formatIsoUtcCompact } from '../../../utils/AccessibilityUtils.ts';

export interface ProvisioningStepperViewProps {
  accessToken: string;
  detail: PlatformOrganizationDetail;
  onDetailUpdated: (detail: PlatformOrganizationDetail) => void;
}

const STEP_LABELS: Record<ProvisioningStepCode, string> = {
  CREATE_TENANT_DB: '1. Crear base de datos de tenant aislada',
  REGISTER_ORGANIZATION_CATALOG: '2. Registrar catálogo de organización',
  RUN_TENANT_MIGRATIONS: '3. Ejecutar migraciones Flyway del tenant',
  CREATE_INITIAL_ADMIN: '4. Crear usuario administrador inicial (ACT-AD)',
  SEED_ORG_SETTINGS: '5. Inicializar parámetros operativos (AMB-03)',
  FINALIZE_ACTIVE: '6. Activar organización y habilitar tráfico',
};

export function ProvisioningStepperView({
  accessToken,
  detail,
  onDetailUpdated,
}: ProvisioningStepperViewProps) {
  const [resuming, setResuming] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  const orderedSteps = [...detail.steps].sort((a, b) => a.stepOrder - b.stepOrder);
  const needsResume =
    detail.organization.status === 'PROVISIONING' ||
    orderedSteps.some((step) => step.status === 'FAILED' || step.status === 'PENDING');

  async function handleResume(): Promise<void> {
    setResuming(true);
    setAlert(null);
    try {
      const updated = await B.platformAdmin.resumeProvisioning(
        accessToken,
        detail.organization.id
      );
      onDetailUpdated(updated);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setResuming(false);
    }
  }

  return (
    <section
      className="card"
      aria-labelledby="provisioning-stepper-heading"
      data-testid="provisioning-stepper"
    >
      <div className="section-header">
        <div>
          <h3 id="provisioning-stepper-heading">
            {resolveMessage('backoffice.platform.stepperHeading')} · {detail.organization.name} (
            <code>{detail.organization.slug}</code>)
          </h3>
          <p className="muted-text">
            BD: <code>{detail.organization.dbName}</code> · Esquema:{' '}
            <strong>{detail.organization.currentSchemaVersion}</strong> · Estado:{' '}
            <span className="badge" data-testid="platform-detail-status">
              {detail.organization.status}
            </span>
          </p>
        </div>

        {needsResume ? (
          <button
            type="button"
            className="btn-primary"
            disabled={resuming}
            onClick={() => void handleResume()}
            data-testid="resume-provisioning-btn"
          >
            {resuming ? 'Reanudando…' : resolveMessage('backoffice.platform.resumeAction')}
          </button>
        ) : null}
      </div>

      {alert ? (
        <div className="alert alert-error" role="alert" data-testid="stepper-error-alert">
          <strong>Error {alert.code}:</strong> {alert.message}
        </div>
      ) : null}

      <table className="data-table" data-testid="provisioning-steps-table">
        <thead>
          <tr>
            <th>Paso</th>
            <th>Estado</th>
            <th>Intentos</th>
            <th>Último error / Completado</th>
          </tr>
        </thead>
        <tbody>
          {orderedSteps.map((step) => (
            <tr key={step.id} data-testid={`provisioning-step-${step.stepCode}`}>
              <td>{STEP_LABELS[step.stepCode] ?? step.stepCode}</td>
              <td>
                <span className="badge" data-testid={`step-status-${step.stepCode}`}>
                  {step.status}
                </span>
              </td>
              <td>{step.attemptCount}</td>
              <td>
                {step.lastErrorDetail
                  ? step.lastErrorDetail
                  : step.completedAt
                    ? formatIsoUtcCompact(step.completedAt)
                    : 'Pendiente'}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
