import { ClockBusiness } from './logic/device/ClockBusiness.ts';
import { SessionStorageBusiness } from './logic/device/SessionStorageBusiness.ts';
import { ConsoleAuditBusiness } from './logic/instance/ConsoleAuditBusiness.ts';
import { ConsoleAuthBusiness } from './logic/instance/ConsoleAuthBusiness.ts';
import { ConsoleBookingBusiness } from './logic/instance/ConsoleBookingBusiness.ts';
import { ConsoleCatalogBusiness } from './logic/instance/ConsoleCatalogBusiness.ts';
import { ForcedBlockBusiness } from './logic/instance/ForcedBlockBusiness.ts';
import { OrganizationSettingsBusiness } from './logic/instance/OrganizationSettingsBusiness.ts';
import { PlatformAdminBusiness } from './logic/instance/PlatformAdminBusiness.ts';
import { ResourceHierarchyBusiness } from './logic/instance/ResourceHierarchyBusiness.ts';
import { WorkspaceAgendaBusiness } from './logic/instance/WorkspaceAgendaBusiness.ts';

const storage = new SessionStorageBusiness();
const clock = new ClockBusiness();

export const B = {
  workspaceAgenda: new WorkspaceAgendaBusiness(storage),
  consoleAuth: new ConsoleAuthBusiness(storage),
  consoleCatalog: new ConsoleCatalogBusiness(),
  consoleBooking: new ConsoleBookingBusiness(),
  consoleAudit: new ConsoleAuditBusiness(),
  resourceHierarchy: new ResourceHierarchyBusiness(),
  forcedBlocks: new ForcedBlockBusiness(),
  platformAdmin: new PlatformAdminBusiness(storage),
  organizationSettings: new OrganizationSettingsBusiness(),
  clock,

  init(): void {
    storage.clearAll();
  },

  terminate(): void {
    storage.clearAll();
  },
};
