import type {
  BlockConflictPreview,
  CreateTemporalBlockCommand,
  ForcedManualBlockResult,
  PreviewTemporalBlockCommand,
} from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { ScopeBusinessBase } from '../../base/ScopeBusinessBase.ts';
import { BackOfficeException } from '../../structs/BackOfficeException.ts';
import { isValidIsoInterval } from '../../utils/RoleGuardUtils.ts';

export class ForcedBlockBusiness extends ScopeBusinessBase {
  async previewConflicts(
    token: string,
    resourceId: string,
    command: PreviewTemporalBlockCommand
  ): Promise<BlockConflictPreview> {
    if (!isValidIsoInterval(command.startAt, command.endAt)) {
      throw new BackOfficeException(500401, 'local-block-preview-interval', [
        { field: 'startAt', message: 'El intervalo temporal del bloqueo no es válido.' },
      ]);
    }
    return this.runSafe(() => R.console().previewBlockConflicts(token, resourceId, command));
  }

  async confirmForcedBlock(
    token: string,
    resourceId: string,
    command: CreateTemporalBlockCommand
  ): Promise<ForcedManualBlockResult> {
    if (!isValidIsoInterval(command.startAt, command.endAt)) {
      throw new BackOfficeException(500401, 'local-block-force-interval', [
        { field: 'startAt', message: 'El intervalo temporal del bloqueo no es válido.' },
      ]);
    }
    return this.runSafe(() => R.console().createForcedBlock(token, resourceId, command));
  }
}
