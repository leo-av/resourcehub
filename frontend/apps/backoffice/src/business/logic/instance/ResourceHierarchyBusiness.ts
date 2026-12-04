import type {
  CatalogResource,
  ResourceHierarchyFamily,
} from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { ScopeBusinessBase } from '../../base/ScopeBusinessBase.ts';
import { BackOfficeException } from '../../structs/BackOfficeException.ts';
import type { ResourceHierarchyNode } from '../../structs/ResourceHierarchyNode.ts';

export class ResourceHierarchyBusiness extends ScopeBusinessBase {
  buildHierarchyTree(resources: CatalogResource[]): ResourceHierarchyNode[] {
    const sorted = [...resources].sort((a, b) => {
      if (a.depth !== b.depth) return a.depth - b.depth;
      return a.code.localeCompare(b.code);
    });
    const nodeById = new Map<string, ResourceHierarchyNode>();
    for (const resource of sorted) {
      nodeById.set(resource.id, { resource, children: [] });
    }

    const roots: ResourceHierarchyNode[] = [];
    for (const resource of sorted) {
      const node = nodeById.get(resource.id)!;
      if (resource.parentId && nodeById.has(resource.parentId)) {
        nodeById.get(resource.parentId)!.children.push(node);
      } else {
        roots.push(node);
      }
    }
    return roots;
  }

  private collectDescendantIds(
    resourceId: string,
    allResources: CatalogResource[]
  ): Set<string> {
    const childrenByParent = new Map<string, CatalogResource[]>();
    for (const res of allResources) {
      if (res.parentId) {
        const list = childrenByParent.get(res.parentId) ?? [];
        list.push(res);
        childrenByParent.set(res.parentId, list);
      }
    }
    const visited = new Set<string>();
    const queue = [resourceId];
    while (queue.length > 0) {
      const current = queue.shift()!;
      for (const child of childrenByParent.get(current) ?? []) {
        if (!visited.has(child.id)) {
          visited.add(child.id);
          queue.push(child.id);
        }
      }
    }
    return visited;
  }

  private computeSubtreeHeight(
    resourceId: string,
    allResources: CatalogResource[]
  ): number {
    const target = allResources.find((r) => r.id === resourceId);
    if (!target) return 1;
    const descendantIds = this.collectDescendantIds(resourceId, allResources);
    let maxDescendantDepth = target.depth;
    for (const id of descendantIds) {
      const desc = allResources.find((r) => r.id === id);
      if (desc && desc.depth > maxDescendantDepth) {
        maxDescendantDepth = desc.depth;
      }
    }
    return maxDescendantDepth - target.depth + 1;
  }

  async inspectHierarchyFamily(
    token: string,
    resourceId: string
  ): Promise<ResourceHierarchyFamily> {
    return this.runSafe(() => R.console().getHierarchyFamily(token, resourceId));
  }

  async reassignParent(
    token: string,
    resourceId: string,
    nextParentId: string | null,
    allResources: CatalogResource[],
    maxResourceDepth: number
  ): Promise<CatalogResource> {
    if (!nextParentId) {
      return this.runSafe(() =>
        R.console().patchResource(token, resourceId, { clearParent: true })
      );
    }

    if (nextParentId === resourceId) {
      throw new BackOfficeException(500303, 'local-hierarchy-self-parent', [
        {
          field: 'parentId',
          message: 'Un recurso no puede asignarse a sí mismo como padre.',
        },
      ]);
    }

    const descendants = this.collectDescendantIds(resourceId, allResources);
    if (descendants.has(nextParentId)) {
      throw new BackOfficeException(500303, 'local-hierarchy-cycle', [
        {
          field: 'parentId',
          message: 'La relación jerárquica solicitada genera un ciclo sobre sus propios hijos.',
        },
      ]);
    }

    const parent = allResources.find((r) => r.id === nextParentId);
    if (parent) {
      const subtreeHeight = this.computeSubtreeHeight(resourceId, allResources);
      if (parent.depth + subtreeHeight > maxResourceDepth) {
        throw new BackOfficeException(500302, 'local-hierarchy-depth', [
          {
            field: 'parentId',
            message: `Supera la profundidad máxima configurada (${maxResourceDepth}).`,
          },
        ]);
      }
    }

    return this.runSafe(() =>
      R.console().patchResource(token, resourceId, { parentId: nextParentId })
    );
  }
}
