import type {
  BackOfficeReservation,
  CalendarException,
  CapacityWindow,
  CreateCalendarExceptionCommand,
  CreateTemporalBlockCommand,
  EffectiveAvailability,
  PageResponse,
  RecurringScheduleSlot,
  Reservation,
  ReservationLineRequest,
  TemporalBlock,
  WeeklyScheduleEntry,
} from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { ScopeBusinessBase } from '../../base/ScopeBusinessBase.ts';
import { BackOfficeException } from '../../structs/BackOfficeException.ts';
import { isValidIsoInterval } from '../../utils/RoleGuardUtils.ts';

export class ConsoleBookingBusiness extends ScopeBusinessBase {
  deriveCapacityWindows(availability: EffectiveAvailability): CapacityWindow[] {
    if (
      availability.availableCapacityWindows &&
      availability.availableCapacityWindows.length > 0
    ) {
      return availability.availableCapacityWindows;
    }
    const safeCapacity = Math.max(0, availability.capacity);
    return availability.availableWindows.map((win) => ({
      startAt: win.startAt,
      endAt: win.endAt,
      remainingCapacity: safeCapacity,
    }));
  }

  async getEffectiveAvailability(
    token: string,
    resourceId: string,
    startAt: string,
    endAt: string
  ): Promise<EffectiveAvailability> {
    if (!isValidIsoInterval(startAt, endAt)) {
      throw new BackOfficeException(500401, 'local-console-avail', [
        { field: 'startAt', message: 'El rango temporal consultado no es válido.' },
      ]);
    }
    return this.runSafe(() => R.console().getAvailability(token, resourceId, startAt, endAt));
  }

  async listWeeklySchedules(token: string, resourceId: string): Promise<RecurringScheduleSlot[]> {
    return this.runSafe(() => R.console().listWeeklySchedules(token, resourceId));
  }

  async replaceWeeklySchedules(
    token: string,
    resourceId: string,
    entries: WeeklyScheduleEntry[]
  ): Promise<RecurringScheduleSlot[]> {
    return this.runSafe(() => R.console().replaceWeeklySchedules(token, resourceId, entries));
  }

  async listExceptions(token: string, resourceId: string): Promise<CalendarException[]> {
    return this.runSafe(() => R.console().listExceptions(token, resourceId));
  }

  async createException(
    token: string,
    resourceId: string,
    command: CreateCalendarExceptionCommand
  ): Promise<CalendarException> {
    return this.runSafe(() => R.console().createException(token, resourceId, command));
  }

  async createTemporalBlock(
    token: string,
    resourceId: string,
    command: CreateTemporalBlockCommand
  ): Promise<TemporalBlock> {
    if (!isValidIsoInterval(command.startAt, command.endAt)) {
      throw new BackOfficeException(500401, 'local-block-interval', [
        { field: 'startAt', message: 'El intervalo temporal del bloqueo no es válido.' },
      ]);
    }
    return this.runSafe(() => R.console().createBlock(token, resourceId, command));
  }

  async releaseTemporalBlock(token: string, blockId: string): Promise<TemporalBlock> {
    return this.runSafe(() => R.console().releaseBlock(token, blockId));
  }

  async listHydratedReservations(
    token: string,
    holderUserId?: string,
    page = 1,
    size = 30
  ): Promise<PageResponse<BackOfficeReservation>> {
    return this.runSafe(() => R.console().listReservations(token, holderUserId, page, size));
  }

  async createAssistedBooking(
    token: string,
    requestedHolderId: string,
    lines: ReservationLineRequest[]
  ): Promise<Reservation> {
    if (!requestedHolderId.trim()) {
      throw new BackOfficeException(100001, 'local-assisted-holder', [
        { field: 'requestedHolderId', message: 'Selecciona el usuario titular (holder) de la reserva.' },
      ]);
    }
    if (lines.length === 0) {
      throw new BackOfficeException(100001, 'local-assisted-lines', [
        { field: 'lines', message: 'Incluye al menos una línea válida.' },
      ]);
    }
    for (let i = 0; i < lines.length; i += 1) {
      const line = lines[i];
      if (!line || !isValidIsoInterval(line.startAt, line.endAt)) {
        throw new BackOfficeException(500401, 'local-assisted-interval', [
          { field: `lines[${i}].startAt`, message: 'Intervalo inválido en línea de reserva.' },
        ]);
      }
      const units = line.requestedUnits ?? 1;
      if (!Number.isInteger(units) || units < 1) {
        throw new BackOfficeException(100001, 'local-assisted-units', [
          { field: `lines[${i}].requestedUnits`, message: 'Las plazas deben ser un entero >= 1.' },
        ]);
      }
    }
    return this.runSafe(() =>
      R.console().createAssistedReservation(token, {
        requestedHolderId: requestedHolderId.trim(),
        lines: lines.map((l) => ({ ...l, requestedUnits: l.requestedUnits ?? 1 })),
      })
    );
  }

  async cancelBooking(token: string, reservationId: string): Promise<Reservation> {
    return this.runSafe(() => R.console().cancelReservation(token, reservationId));
  }
}
