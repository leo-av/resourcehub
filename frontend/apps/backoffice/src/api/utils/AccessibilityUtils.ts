import type { ResourceNature } from '@resourcehub/shared-ui-contracts';

const NATURE_LABELS: Record<ResourceNature, string> = {
  SPACE: 'Espacio',
  EQUIPMENT: 'Equipamiento',
  PERSON: 'Persona',
  GENERIC_OBJECT: 'Objeto genérico',
  CUSTOM: 'Personalizado',
};

export function labelNature(nature: ResourceNature): string {
  return NATURE_LABELS[nature] ?? nature;
}

export function formatIsoUtcCompact(iso: string): string {
  return iso.replace('T', ' ').replace(':00Z', ' UTC').replace('Z', ' UTC');
}
