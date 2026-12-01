import type { ResourceNature, ReservationStatus } from '@resourcehub/shared-ui-contracts';

const NATURE_LABELS: Record<ResourceNature, string> = {
  SPACE: 'Espacio',
  EQUIPMENT: 'Equipamiento',
  PERSON: 'Persona',
  GENERIC_OBJECT: 'Objeto genérico',
  CUSTOM: 'Personalizado',
};

const RESERVATION_STATUS_LABELS: Record<ReservationStatus, string> = {
  CONFIRMED: 'Confirmada',
  PENDING: 'Pendiente',
  CANCELLED: 'Cancelada',
  REJECTED: 'Rechazada',
  EXPIRED: 'Expirada',
  COMPLETED: 'Completada',
  NO_SHOW: 'No presentado',
};

export function labelNature(nature: ResourceNature): string {
  return NATURE_LABELS[nature] ?? nature;
}

export function labelReservationStatus(status: ReservationStatus): string {
  return RESERVATION_STATUS_LABELS[status] ?? status;
}

export function formatIsoUtcCompact(iso: string): string {
  return iso.replace('T', ' ').replace(':00Z', ' UTC').replace('Z', ' UTC');
}
