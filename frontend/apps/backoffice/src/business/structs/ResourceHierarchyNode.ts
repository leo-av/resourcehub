import type { CatalogResource } from '@resourcehub/shared-ui-contracts';

export interface ResourceHierarchyNode {
  resource: CatalogResource;
  children: ResourceHierarchyNode[];
}
