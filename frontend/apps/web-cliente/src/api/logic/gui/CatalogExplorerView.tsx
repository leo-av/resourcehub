import { useEffect, useState } from 'react';
import {
  resolveMessage,
  type CatalogResource,
  type ResourceNature,
  type ResourceType,
} from '@resourcehub/shared-ui-contracts';
import { B } from '../../../business/B.ts';
import { buildErrorAlert } from '../../base/ViewBase.ts';
import type { ViewAlert } from '../../structs/ViewAlert.ts';
import { labelNature } from '../../utils/AccessibilityUtils.ts';

export interface CatalogExplorerViewProps {
  accessToken: string;
  selectedResourceId: string | null;
  onSelectForAvailability: (resource: CatalogResource) => void;
  onAddToComposer: (resource: CatalogResource) => void;
}

const ALL_NATURES: ResourceNature[] = ['SPACE', 'EQUIPMENT', 'PERSON', 'GENERIC_OBJECT', 'CUSTOM'];

export function CatalogExplorerView({
  accessToken,
  selectedResourceId,
  onSelectForAvailability,
  onAddToComposer,
}: CatalogExplorerViewProps) {
  const [natureFilter, setNatureFilter] = useState<ResourceNature | ''>('');
  const [resourceTypes, setResourceTypes] = useState<ResourceType[]>([]);
  const [resources, setResources] = useState<CatalogResource[]>([]);
  const [loading, setLoading] = useState(false);
  const [alert, setAlert] = useState<ViewAlert | null>(null);

  async function loadCatalog(filter: ResourceNature | ''): Promise<void> {
    setLoading(true);
    setAlert(null);
    try {
      const [types, resPage] = await Promise.all([
        B.catalog.listResourceTypes(accessToken, filter || undefined),
        B.catalog.listAvailableResources(accessToken, 1, 50),
      ]);
      setResourceTypes(types);
      const activeTypeIds = new Set(types.map((t) => t.id));
      const filteredResources = filter
        ? resPage.items.filter((item) => activeTypeIds.has(item.resourceTypeId))
        : resPage.items;
      setResources(filteredResources);
    } catch (err) {
      setAlert(buildErrorAlert(err));
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void loadCatalog(natureFilter);
  }, [accessToken, natureFilter]);

  const typeMap = new Map(resourceTypes.map((t) => [t.id, t]));

  return (
    <section className="card" aria-labelledby="catalog-explorer-heading">
      <div className="section-header">
        <div>
          <h2 id="catalog-explorer-heading">{resolveMessage('app.catalog.heading')}</h2>
          <p className="muted-text">Tipos activos y recursos habilitados para reserva directa.</p>
        </div>

        <div className="filter-bar">
          <label htmlFor="catalog-nature-filter">{resolveMessage('app.catalog.natureFilterLabel')}</label>
          <select
            id="catalog-nature-filter"
            value={natureFilter}
            onChange={(e) => setNatureFilter((e.target.value as ResourceNature | '') || '')}
            data-testid="catalog-nature-select"
          >
            <option value="">{resolveMessage('app.catalog.allNatures')}</option>
            {ALL_NATURES.map((nat) => (
              <option key={nat} value={nat}>
                {labelNature(nat)}
              </option>
            ))}
          </select>
        </div>
      </div>

      {alert ? (
        <div className="alert alert-error" role="alert">
          <strong>Error {alert.code}:</strong> {alert.message}
        </div>
      ) : null}

      {loading ? (
        <p aria-live="polite">Cargando catálogo…</p>
      ) : resources.length === 0 ? (
        <p className="empty-state" data-testid="catalog-empty">
          {resolveMessage('app.catalog.empty')}
        </p>
      ) : (
        <ul className="resource-grid" data-testid="catalog-resource-list">
          {resources.map((resource) => {
            const typeInfo = typeMap.get(resource.resourceTypeId);
            const isSelected = selectedResourceId === resource.id;
            return (
              <li
                key={resource.id}
                className={`resource-tile ${isSelected ? 'is-selected' : ''}`}
                data-testid={`catalog-resource-${resource.code}`}
              >
                <div className="tile-top">
                  <span className="code-chip">{resource.code}</span>
                  {typeInfo ? (
                    <span className="nature-badge">{labelNature(typeInfo.nature)}</span>
                  ) : null}
                </div>
                <h3>{resource.name}</h3>
                {resource.description ? <p className="muted-text">{resource.description}</p> : null}
                <div className="tile-meta">
                  <span>Aforo: {resource.capacity}</span>
                  <span>Estado: {resource.status}</span>
                </div>
                <div className="tile-actions">
                  <button
                    type="button"
                    className="btn-secondary"
                    onClick={() => onSelectForAvailability(resource)}
                    data-testid={`availability-btn-${resource.code}`}
                  >
                    {resolveMessage('app.catalog.checkAvailability')}
                  </button>
                  <button
                    type="button"
                    className="btn-primary"
                    onClick={() => onAddToComposer(resource)}
                    data-testid={`add-composer-btn-${resource.code}`}
                  >
                    Añadir a reserva
                  </button>
                </div>
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
