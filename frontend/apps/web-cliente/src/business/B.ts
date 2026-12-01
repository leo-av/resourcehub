import { ClockBusiness } from './logic/device/ClockBusiness.ts';
import { SessionStorageBusiness } from './logic/device/SessionStorageBusiness.ts';
import { AppAuthBusiness } from './logic/instance/AppAuthBusiness.ts';
import { AppHistoryBusiness } from './logic/instance/AppHistoryBusiness.ts';
import { BookingComposerBusiness } from './logic/instance/BookingComposerBusiness.ts';
import { CatalogExplorerBusiness } from './logic/instance/CatalogExplorerBusiness.ts';

const storage = new SessionStorageBusiness();
const clock = new ClockBusiness();

export const B = {
  auth: new AppAuthBusiness(storage),
  catalog: new CatalogExplorerBusiness(),
  booking: new BookingComposerBusiness(),
  history: new AppHistoryBusiness(),
  clock,

  init(): void {
    storage.clear();
  },

  terminate(): void {
    storage.clear();
  },
};
