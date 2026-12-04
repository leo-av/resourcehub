import { useState, type FormEvent } from 'react';
import {
  resolveMessage,
  type CatalogResource,
  type ResourceNature,
  type ResourceStatus,
  type ResourceType,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';
import { labelNature } from '../../../utils/AccessibilityUtils.ts';
import { ResourceHierarchyTreeView } from './ResourceHierarchyTreeView.tsx';

export interface ResourceCatalogViewProps {
  accessToken: string;
  resourceTypes: ResourceType[];
  resources: CatalogResource[];
  maxResourceDepth?: number;
  onRefresh: () => Promise<void>;
}

const NATURES: ResourceNature[] = ['SPACE', 'EQUIPMENT', 'PERSON', 'GENERIC_OBJECT', 'CUSTOM'];

export function ResourceCatalogView({
  accessToken,
  resourceTypes,
  resources,
  maxResourceDepth = 3,
  onRefresh,
}: ResourceCatalogViewProps) {
  const [rtCode, setRtCode] = useState('');
  const [rtName, setRtName] = useState('');
  const [rtNature, setRtNature] = useState<ResourceNature>('SPACE');

  const [resTypeId, setResTypeId] = useState(resourceTypes[0]?.id ?? '');
  const [resCode, setResCode] = useState('');
  const [resName, setResName] = useState('');
  const [resCapacity, setResCapacity] = useState(1);
  const [resParentId, setResParentId] = useState('');

  const [alert, setAlert] = useState<ViewAlert | null>(null);
  const [busy, setBusy] = useState(false);

  async function handleCreateType(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setBusy(true);
    setAlert(null);
    try {
      const created = await B.consoleCatalog.createResourceType(accessToken, {
        code: rtCode.trim(),
        name: rtName.trim(),
        nature: rtNature,
      });
      setRtCode('');
      setRtName('');
      setResTypeId(created.id);
      setAlert({ kind: 'success', message: `Tipo ${created.name} (${labelNature(created.nature)}) creado.` });
      await onRefresh();
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleCreateResource(event: FormEvent<HTMLFormElement>): Promise<void> {
    event.preventDefault();
    setBusy(true);
    setAlert(null);
    try {
      const typeId = resTypeId || resourceTypes[0]?.id || '';
      const created = await B.consoleCatalog.createResource(accessToken, {
        resourceTypeId: typeId,
        code: resCode.trim(),
        name: resName.trim(),
        capacity: Number(resCapacity) || 1,
        parentId: resParentId || undefined,
      });
      setResCode('');
      setResName('');
      setResParentId('');
      setAlert({ kind: 'success', message: `Recurso ${created.name} creado.` });
      await onRefresh();
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleToggleStatus(resource: CatalogResource): Promise<void> {
    setBusy(true);
    setAlert(null);
    try {
      const nextStatus: ResourceStatus =
        resource.status === 'AVAILABLE' ? 'DISABLED' : 'AVAILABLE';
      await B.consoleCatalog.toggleResourceStatus(accessToken, resource.id, nextStatus);
      await onRefresh();
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card" aria-labelledby="console-catalog-heading">
      <div className="section-header">
        <div>
          <h2 id="console-catalog-heading">{resolveMessage('backoffice.console.catalogHeading')}</h2>
          <p className="muted-text">Gestión de tipos por naturaleza (D-10) y estado operativo.</p>
        </div>
      </div>

      {alert ? (
        <div
          className={`alert ${alert.kind === 'error' ? 'alert-error' : 'alert-success'}`}
          role="alert"
        >
          {alert.code ? <strong>Error {alert.code}: </strong> : null}
          {alert.message}
        </div>
      ) : null}

      <div className="two-col-grid">
        <form onSubmit={handleCreateType} className="card-subpanel stack-form">
          <h3>Nuevo Tipo de Recurso</h3>
          <div className="field-group">
            <label htmlFor="rt-code">Código</label>
            <input
              id="rt-code"
              type="text"
              value={rtCode}
              onChange={(e) => setRtCode(e.target.value)}
              required
              data-testid="rt-code-input"
            />
          </div>
          <div className="field-group">
            <label htmlFor="rt-name">Nombre</label>
            <input
              id="rt-name"
              type="text"
              value={rtName}
              onChange={(e) => setRtName(e.target.value)}
              required
              data-testid="rt-name-input"
            />
          </div>
          <div className="field-group">
            <label htmlFor="rt-nature">Naturaleza (D-10)</label>
            <select
              id="rt-nature"
              value={rtNature}
              onChange={(e) => setRtNature(e.target.value as ResourceNature)}
              data-testid="rt-nature-select"
            >
              {NATURES.map((nat) => (
                <option key={nat} value={nat}>
                  {labelNature(nat)} ({nat})
                </option>
              ))}
            </select>
          </div>
          <button type="submit" className="btn-primary" disabled={busy} data-testid="rt-submit-btn">
            Crear tipo
          </button>
        </form>

        <form onSubmit={handleCreateResource} className="card-subpanel stack-form">
          <h3>Nuevo Recurso</h3>
          <div className="field-group">
            <label htmlFor="res-type-id">Tipo de recurso</label>
            <select
              id="res-type-id"
              value={resTypeId || resourceTypes[0]?.id || ''}
              onChange={(e) => setResTypeId(e.target.value)}
              data-testid="res-type-select"
            >
              {resourceTypes.map((rt) => (
                <option key={rt.id} value={rt.id}>
                  {rt.name} ({labelNature(rt.nature)})
                </option>
              ))}
            </select>
          </div>
          <div className="field-group">
            <label htmlFor="res-code">Código</label>
            <input
              id="res-code"
              type="text"
              value={resCode}
              onChange={(e) => setResCode(e.target.value)}
              required
              data-testid="res-code-input"
            />
          </div>
          <div className="field-group">
            <label htmlFor="res-name">Nombre</label>
            <input
              id="res-name"
              type="text"
              value={resName}
              onChange={(e) => setResName(e.target.value)}
              required
              data-testid="res-name-input"
            />
          </div>
          <div className="field-group">
            <label htmlFor="res-capacity">Capacidad</label>
            <input
              id="res-capacity"
              type="number"
              min={1}
              value={resCapacity}
              onChange={(e) => setResCapacity(Number(e.target.value))}
              data-testid="res-capacity-input"
            />
          </div>
          <div className="field-group">
            <label htmlFor="res-parent-id">
              {resolveMessage('backoffice.console.hierarchy.parentLabel')}
            </label>
            <select
              id="res-parent-id"
              value={resParentId}
              onChange={(e) => setResParentId(e.target.value)}
              data-testid="res-parent-select"
            >
              <option value="">{resolveMessage('backoffice.console.hierarchy.rootOption')}</option>
              {resources.map((r) => (
                <option key={r.id} value={r.id}>
                  {r.name} ({r.code}) · nivel {r.depth}
                </option>
              ))}
            </select>
          </div>
          <button type="submit" className="btn-primary" disabled={busy} data-testid="res-submit-btn">
            Crear recurso
          </button>
        </form>
      </div>

      <table className="data-table" data-testid="console-resources-table">
        <thead>
          <tr>
            <th>Código</th>
            <th>Nombre</th>
            <th>Capacidad</th>
            <th>Nivel</th>
            <th>Estado</th>
            <th>Acción</th>
          </tr>
        </thead>
        <tbody>
          {resources.map((r) => (
            <tr key={r.id} data-testid={`console-res-row-${r.code}`}>
              <td>{r.code}</td>
              <td>{r.name}</td>
              <td>{r.capacity}</td>
              <td>{r.depth}</td>
              <td>
                <span className="code-chip">{r.status}</span>
              </td>
              <td>
                <button
                  type="button"
                  className="btn-secondary"
                  disabled={busy}
                  onClick={() => void handleToggleStatus(r)}
                  data-testid={`toggle-status-${r.code}`}
                >
                  {r.status === 'AVAILABLE' ? 'Deshabilitar' : 'Habilitar'}
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>

      <ResourceHierarchyTreeView
        accessToken={accessToken}
        resources={resources}
        maxResourceDepth={maxResourceDepth}
        onRefresh={onRefresh}
      />
    </section>
  );
}
