import type {
  CapacityWindow,
  EffectiveAvailability,
  PageResponse,
  Reservation,
  ReservationHistoryEntry,
} from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { StateBusiness } from '../../base/StateBusiness.ts';
import { AppClientException } from '../../structs/AppClientException.ts';
import type { BookingDraftLine } from '../../structs/BookingDraftLine.ts';
import { isValidIsoInterval } from '../../utils/ValidationUtils.ts';

export class BookingComposerBusiness extends StateBusiness {
  deriveCapacityWindows(availability: EffectiveAvailability): CapacityWindow[] {
    if (
      availability.availableCapacityWindows &&
      availability.availableCapacityWindows.length > 0
    ) {
      return availability.availableCapacityWindows;
    }
    const fallbackCap = Math.max(0, availability.capacity);
    return availability.availableWindows.map((win) => ({
      startAt: win.startAt,
      endAt: win.endAt,
      remainingCapacity: fallbackCap,
    }));
  }

  private validateLines(lines: BookingDraftLine[]): void {
    if (lines.length === 0) {
      throw new AppClientException(100001, 'local-lines-validation', [
        { field: 'lines', message: 'Debes añadir al menos una línea de reserva.' },
      ]);
    }
    for (let i = 0; i < lines.length; i += 1) {
      const line = lines[i];
      if (!line || !line.resourceId.trim()) {
        throw new AppClientException(100001, 'local-lines-validation', [
          { field: `lines[${i}].resourceId`, message: 'Selecciona un recurso válido.' },
        ]);
      }
      if (!isValidIsoInterval(line.startAt, line.endAt)) {
        throw new AppClientException(500401, 'local-lines-validation', [
          {
            field: `lines[${i}].startAt`,
            message: 'La fecha de inicio debe ser anterior a la de fin.',
          },
        ]);
      }
      if (!Number.isInteger(line.requestedUnits) || line.requestedUnits < 1) {
        throw new AppClientException(100001, 'local-lines-validation', [
          {
            field: `lines[${i}].requestedUnits`,
            message: 'Las plazas solicitadas deben ser un entero >= 1.',
          },
        ]);
      }
      if (
        typeof line.maxSelectableUnits === 'number' &&
        line.requestedUnits > line.maxSelectableUnits
      ) {
        throw new AppClientException(400502, 'local-capacity-exceeded', [
          {
            field: `lines[${i}].requestedUnits`,
            message: `Solo quedan ${line.maxSelectableUnits} plaza(s) disponibles en esa franja.`,
          },
        ]);
      }
    }
  }

  async createCompositeBooking(
    token: string,
    lines: BookingDraftLine[]
  ): Promise<Reservation> {
    this.validateLines(lines);
    return this.runSafe(() =>
      R.app().createReservation(token, {
        lines: lines.map((line) => ({
          resourceId: line.resourceId,
          startAt: line.startAt,
          endAt: line.endAt,
          requestedUnits: line.requestedUnits,
        })),
      })
    );
  }

  async modifyBooking(
    token: string,
    reservationId: string,
    lines: BookingDraftLine[]
  ): Promise<Reservation> {
    this.validateLines(lines);
    return this.runSafe(() =>
      R.app().modifyReservation(token, reservationId, {
        lines: lines.map((line) => ({
          resourceId: line.resourceId,
          startAt: line.startAt,
          endAt: line.endAt,
          requestedUnits: line.requestedUnits || 1,
        })),
      })
    );
  }

  async cancelBooking(token: string, reservationId: string): Promise<Reservation> {
    return this.runSafe(() => R.app().cancelReservation(token, reservationId));
  }

  async listOwnReservations(
    token: string,
    page = 1,
    size = 20
  ): Promise<PageResponse<Reservation>> {
    return this.runSafe(() => R.app().listOwnReservations(token, page, size));
  }

  async getReservationHistory(
    token: string,
    reservationId: string
  ): Promise<ReservationHistoryEntry[]> {
    return this.runSafe(() => R.app().getReservationHistory(token, reservationId));
  }
}
