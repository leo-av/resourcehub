import type {
  CatalogResource,
  EffectiveAvailability,
  PageResponse,
  ResourceNature,
  ResourceType,
} from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { StateBusiness } from '../../base/StateBusiness.ts';
import { AppClientException } from '../../structs/AppClientException.ts';
import { isValidIsoInterval } from '../../utils/ValidationUtils.ts';

export class CatalogExplorerBusiness extends StateBusiness {
  async listResourceTypes(token: string, nature?: ResourceNature): Promise<ResourceType[]> {
    return this.runSafe(() => R.app().listResourceTypes(token, nature));
  }

  async listAvailableResources(
    token: string,
    page = 1,
    size = 20
  ): Promise<PageResponse<CatalogResource>> {
    return this.runSafe(async () => {
      const result = await R.app().listResources(token, page, size);
      return {
        ...result,
        items: result.items.filter((item) => item.status === 'AVAILABLE'),
      };
    });
  }

  async getEffectiveAvailability(
    token: string,
    resourceId: string,
    startAt: string,
    endAt: string
  ): Promise<EffectiveAvailability> {
    if (!isValidIsoInterval(startAt, endAt)) {
      throw new AppClientException(500401, 'local-interval-validation', [
        { field: 'startAt', message: 'El intervalo temporal no es válido.' },
      ]);
    }
    return this.runSafe(() => R.app().getAvailability(token, resourceId, startAt, endAt));
  }
}
