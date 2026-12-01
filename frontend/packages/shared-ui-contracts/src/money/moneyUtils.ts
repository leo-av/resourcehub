import { ContractValidationException } from '../contracts/responseWrapper.ts';

export function formatMoneyMinor(
  amountMinor: number,
  currencyCode = 'EUR',
  locale = 'es-ES'
): string {
  if (!Number.isInteger(amountMinor) || !Number.isSafeInteger(amountMinor)) {
    throw new ContractValidationException(
      `amountMinor debe ser entero en unidades menores, recibido: ${String(amountMinor)}`
    );
  }
  const normalizedCurrency = currencyCode.trim().toUpperCase();
  const fractionDigits = normalizedCurrency === 'JPY' ? 0 : 2;
  const divisor = 10 ** fractionDigits;
  const units = Math.trunc(amountMinor / divisor);
  const remainder = Math.abs(amountMinor % divisor);
  const sign = amountMinor < 0 && units === 0 ? '-' : '';
  const decimalText =
    fractionDigits === 0
      ? `${sign}${units}`
      : `${sign}${units}.${String(remainder).padStart(fractionDigits, '0')}`;
  return new Intl.NumberFormat(locale, {
    style: 'currency',
    currency: normalizedCurrency,
    minimumFractionDigits: fractionDigits,
    maximumFractionDigits: fractionDigits,
  }).format(Number(decimalText));
}
