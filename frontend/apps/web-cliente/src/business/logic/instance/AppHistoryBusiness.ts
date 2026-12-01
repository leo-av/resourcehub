import type { ReservationHistoryEntry } from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { StateBusiness } from '../../base/StateBusiness.ts';

export class AppHistoryBusiness extends StateBusiness {
  async loadHistory(token: string, reservationId: string): Promise<ReservationHistoryEntry[]> {
    return this.runSafe(() => R.app().getReservationHistory(token, reservationId));
  }
}
