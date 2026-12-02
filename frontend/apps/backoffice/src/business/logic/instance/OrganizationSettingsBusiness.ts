import type {
  ErrorDetail,
  OrganizationSettings,
  UpdateOrganizationSettingsCommand,
  UserRole,
} from '@resourcehub/shared-ui-contracts';
import { R } from '../../../repository/R.ts';
import { ScopeBusinessBase } from '../../base/ScopeBusinessBase.ts';
import { BackOfficeException } from '../../structs/BackOfficeException.ts';
import { assertCanMutateOrganizationSettings } from '../../utils/RoleGuardUtils.ts';

export class OrganizationSettingsBusiness extends ScopeBusinessBase {
  async loadSettings(token: string): Promise<OrganizationSettings> {
    return this.runSafe(() => R.console().getOrganizationSettings(token));
  }

  async saveSettings(
    token: string,
    actorRole: UserRole,
    command: UpdateOrganizationSettingsCommand
  ): Promise<OrganizationSettings> {
    assertCanMutateOrganizationSettings(actorRole);

    const cleanTz = command.timeZoneId.trim();
    const cleanCurrency = command.defaultCurrencyCode.trim().toUpperCase();
    const errors: ErrorDetail[] = [];

    if (!cleanTz) {
      errors.push({ field: 'timeZoneId', message: 'La zona horaria IANA es obligatoria.' });
    }
    if (!/^[A-Z]{3}$/.test(cleanCurrency)) {
      errors.push({
        field: 'defaultCurrencyCode',
        message: 'El código de moneda ISO-4217 debe tener 3 letras (ej. EUR, USD, MXN).',
      });
    }
    if (!Number.isInteger(command.maxResourceDepth) || command.maxResourceDepth < 1) {
      errors.push({
        field: 'maxResourceDepth',
        message: 'La profundidad máxima del árbol debe ser al menos 1.',
      });
    }
    if (!Number.isInteger(command.seriesMaxHorizonDays) || command.seriesMaxHorizonDays < 1) {
      errors.push({
        field: 'seriesMaxHorizonDays',
        message: 'El horizonte máximo de series debe ser al menos 1 día.',
      });
    }
    if (!Number.isInteger(command.seriesMaxOccurrences) || command.seriesMaxOccurrences < 1) {
      errors.push({
        field: 'seriesMaxOccurrences',
        message: 'El número máximo de ocurrencias debe ser al menos 1.',
      });
    }
    if (!Number.isInteger(command.waitlistMaxEntries) || command.waitlistMaxEntries < 0) {
      errors.push({
        field: 'waitlistMaxEntries',
        message: 'El límite de lista de espera no puede ser negativo.',
      });
    }
    if (
      !Number.isInteger(command.waitlistOfferWindowMinutes) ||
      command.waitlistOfferWindowMinutes < 1
    ) {
      errors.push({
        field: 'waitlistOfferWindowMinutes',
        message: 'La ventana de oferta de lista de espera debe ser al menos 1 minuto.',
      });
    }
    if (
      !Number.isInteger(command.approvalExpirationWindowHours) ||
      command.approvalExpirationWindowHours < 1
    ) {
      errors.push({
        field: 'approvalExpirationWindowHours',
        message: 'La ventana de expiración de aprobaciones debe ser al menos 1 hora.',
      });
    }
    if (
      !Number.isInteger(command.attendanceAutoCompleteWindowHours) ||
      command.attendanceAutoCompleteWindowHours < 1
    ) {
      errors.push({
        field: 'attendanceAutoCompleteWindowHours',
        message: 'La ventana de autocompletado de asistencia debe ser al menos 1 hora.',
      });
    }

    if (errors.length > 0) {
      throw new BackOfficeException(100001, 'validation', errors);
    }

    return this.runSafe(() =>
      R.console().updateOrganizationSettings(token, {
        ...command,
        timeZoneId: cleanTz,
        defaultCurrencyCode: cleanCurrency,
      })
    );
  }
}
