import { useState } from 'react';
import {
  resolveMessage,
  type CatalogResource,
  type ResourceHierarchyFamily,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../../business/B.ts';
import type { ResourceHierarchyNode } from '../../../../business/structs/ResourceHierarchyNode.ts';
import { buildBackOfficeErrorAlert } from '../../../base/ViewBase.ts';
import type { ViewAlert } from '../../../structs/ViewAlert.ts';

export interface ResourceHierarchyTreeViewProps {
  accessToken: string;
  resources: CatalogResource[];
  maxResourceDepth: number;
  onRefresh: () => Promise<void>;
}

function HierarchyBranch({
  node,
  selectedId,
  maxDepth,
  onSelect,
}: {
  node: ResourceHierarchyNode;
  selectedId: string;
  maxDepth: number;
  onSelect: (resource: CatalogResource) => void;
}) {
  const isSelected = node.resource.id === selectedId;
  return (
    <li
      role="treeitem"
      aria-selected={isSelected}
      aria-expanded={node.children.length > 0 ? true : undefined}
      style={{ marginLeft: `${node.resource.depth * 1.25}rem`, marginTop: '0.4rem' }}
      data-testid={`tree-node-${node.resource.code}`}
    >
      <div className="res-header">
        <span>
          <strong>{node.resource.name}</strong> (<code>{node.resource.code}</code>) · Nivel{' '}
          <span className="code-chip" data-testid={`tree-depth-${node.resource.code}`}>
            {node.resource.depth}/{maxDepth}
          </span>{' '}
          · Ruta <code>{node.resource.hierarchyPath}</code>
        </span>
        <button
          type="button"
          className={isSelected ? 'btn-primary' : 'btn-secondary'}
          onClick={() => onSelect(node.resource)}
          data-testid={`tree-select-${node.resource.code}`}
        >
          {isSelected ? 'Seleccionado' : 'Gestionar jerarquía'}
        </button>
      </div>
      {node.children.length > 0 ? (
        <ul role="group" className="line-summary-list">
          {node.children.map((child) => (
            <HierarchyBranch
              key={child.resource.id}
              node={child}
              selectedId={selectedId}
              maxDepth={maxDepth}
              onSelect={onSelect}
            />
          ))}
        </ul>
      ) : null}
    </li>
  );
}

export function ResourceHierarchyTreeView({
  accessToken,
  resources,
  maxResourceDepth,
  onRefresh,
}: ResourceHierarchyTreeViewProps) {
  const tree = B.resourceHierarchy.buildHierarchyTree(resources);
  const [selectedResourceId, setSelectedResourceId] = useState<string>(resources[0]?.id ?? '');
  const [targetParentId, setTargetParentId] = useState<string>('');
  const [family, setFamily] = useState<ResourceHierarchyFamily | null>(null);
  const [alert, setAlert] = useState<ViewAlert | null>(null);
  const [busy, setBusy] = useState(false);

  const effectiveSelectedId =
    resources.some((r) => r.id === selectedResourceId)
      ? selectedResourceId
      : (resources[0]?.id ?? '');
  const selectedResource = resources.find((r) => r.id === effectiveSelectedId) ?? null;

  async function handleReassignParent(): Promise<void> {
    if (!selectedResource) return;
    setBusy(true);
    setAlert(null);
    try {
      const updated = await B.resourceHierarchy.reassignParent(
        accessToken,
        selectedResource.id,
        targetParentId || null,
        resources,
        maxResourceDepth
      );
      setAlert({
        kind: 'success',
        message: `Jerarquía de ${updated.code} actualizada (profundidad ${updated.depth}/${maxResourceDepth}).`,
      });
      await onRefresh();
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleDetachToRoot(): Promise<void> {
    if (!selectedResource) return;
    setBusy(true);
    setAlert(null);
    try {
      const updated = await B.resourceHierarchy.reassignParent(
        accessToken,
        selectedResource.id,
        null,
        resources,
        maxResourceDepth
      );
      setTargetParentId('');
      setAlert({
        kind: 'success',
        message: `${updated.code} convertido en nodo raíz (depth 0).`,
      });
      await onRefresh();
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleInspectFamily(): Promise<void> {
    if (!selectedResource) return;
    setBusy(true);
    setAlert(null);
    try {
      const loaded = await B.resourceHierarchy.inspectHierarchyFamily(
        accessToken,
        selectedResource.id
      );
      setFamily(loaded);
    } catch (err) {
      setAlert(buildBackOfficeErrorAlert(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="card-subpanel" style={{ marginTop: '1.25rem' }} data-testid="resource-hierarchy-panel">
      <div className="section-header">
        <div>
          <h3>{resolveMessage('backoffice.console.hierarchy.heading')}</h3>
          <p className="muted-text">
            {resolveMessage('backoffice.console.hierarchy.maxDepthLabel')}:{' '}
            <strong data-testid="hierarchy-max-depth">{maxResourceDepth}</strong>
          </p>
        </div>
      </div>

      {alert ? (
        <div
          className={`alert ${alert.kind === 'error' ? 'alert-error' : 'alert-success'}`}
          role="alert"
          data-testid="hierarchy-alert"
        >
          {alert.code ? <strong>Error {alert.code}: </strong> : null}
          {alert.message}
        </div>
      ) : null}

      {tree.length === 0 ? (
        <p className="empty-state">No hay recursos registrados en el catálogo.</p>
      ) : (
        <ul role="tree" aria-label="Árbol jerárquico de recursos" className="reservation-list" data-testid="hierarchy-tree">
          {tree.map((rootNode) => (
            <HierarchyBranch
              key={rootNode.resource.id}
              node={rootNode}
              selectedId={effectiveSelectedId}
              maxDepth={maxResourceDepth}
              onSelect={(res) => {
                setSelectedResourceId(res.id);
                setTargetParentId(res.parentId ?? '');
                setFamily(null);
              }}
            />
          ))}
        </ul>
      )}

      {selectedResource ? (
        <div className="inline-form" style={{ marginTop: '1rem' }}>
          <div className="field-group">
            <label htmlFor="hierarchy-target-read">Recurso seleccionado</label>
            <input
              id="hierarchy-target-read"
              type="text"
              value={`${selectedResource.name} (${selectedResource.code})`}
              readOnly
            />
          </div>

          <div className="field-group">
            <label htmlFor="hierarchy-parent-select">
              {resolveMessage('backoffice.console.hierarchy.parentLabel')}
            </label>
            <select
              id="hierarchy-parent-select"
              value={targetParentId}
              onChange={(e) => setTargetParentId(e.target.value)}
              data-testid="hierarchy-parent-select"
            >
              <option value="">{resolveMessage('backoffice.console.hierarchy.rootOption')}</option>
              {resources.map((r) => (
                <option key={r.id} value={r.id}>
                  {r.name} ({r.code}) · nivel {r.depth}
                </option>
              ))}
            </select>
          </div>

          <button
            type="button"
            className="btn-primary"
            disabled={busy}
            onClick={() => void handleReassignParent()}
            data-testid="hierarchy-move-btn"
          >
            {resolveMessage('backoffice.console.hierarchy.moveButton')}
          </button>

          <button
            type="button"
            className="btn-secondary"
            disabled={busy || !selectedResource.parentId}
            onClick={() => void handleDetachToRoot()}
            data-testid="hierarchy-detach-btn"
          >
            {resolveMessage('backoffice.console.hierarchy.detachButton')}
          </button>

          <button
            type="button"
            className="btn-ghost"
            disabled={busy}
            onClick={() => void handleInspectFamily()}
            data-testid="hierarchy-inspect-btn"
          >
            {resolveMessage('backoffice.console.hierarchy.inspectButton')}
          </button>
        </div>
      ) : null}

      {family ? (
        <div className="windows-panel" style={{ marginTop: '0.75rem' }} data-testid="hierarchy-family-panel">
          <p className="muted-text">
            Familia de <strong>{family.target.code}</strong> · Ancestros:{' '}
            <strong>{family.ancestors.map((a) => a.code).join(' → ') || 'Ninguno (Raíz)'}</strong> ·
            Descendientes:{' '}
            <strong>{family.descendants.map((d) => d.code).join(', ') || 'Ninguno'}</strong>
          </p>
        </div>
      ) : null}
    </div>
  );
}
