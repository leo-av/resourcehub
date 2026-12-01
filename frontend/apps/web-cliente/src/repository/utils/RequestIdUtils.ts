import { resolveOrGenerateRequestId } from '@resourcehub/shared-ui-contracts';

export function buildCorrelationRequestId(candidate?: string): string {
  return resolveOrGenerateRequestId(candidate);
}
