import type { AuditLogEntry, PageResponse } from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { ScopeBusinessBase } from '../../base/ScopeBusinessBase.ts';

export class ConsoleAuditBusiness extends ScopeBusinessBase {
  async listAuditLogs(
    token: string,
    operationCode?: string,
    page = 1,
    size = 30
  ): Promise<PageResponse<AuditLogEntry>> {
    return this.runSafe(() => R.console().listAuditLogs(token, operationCode, page, size));
  }
}
