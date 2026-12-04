import { test, expect } from '@playwright/test';

test.describe('EXP-01 WebCliente (TT-037, TT-038, TT-039 — AMB-01)', () => {
  test('flujo E2E completo: login -> catálogo 5 naturalezas -> disponibilidad -> reserva compuesta con error de línea -> modificación -> cancelación -> histórico', async ({
    page,
  }) => {
    await page.goto('http://org-alfa.localhost:4173');

    await expect(page.getByTestId('tenant-host-badge')).toContainText('org-alfa.localhost');

    await page.getByLabel('Correo electrónico').fill('cliente@org-alfa.es');
    await page.getByLabel('Contraseña').fill('Password123!');
    await page.getByTestId('app-login-submit').click();

    await expect(page.getByTestId('catalog-resource-SALA-ORG-ALFA')).toBeVisible();

    await page.getByTestId('catalog-nature-select').selectOption('EQUIPMENT');
    await expect(page.getByTestId('catalog-resource-KIT-ORG-ALFA')).toBeVisible();

    await page.getByTestId('catalog-nature-select').selectOption('');
    await page.getByTestId('availability-btn-SALA-ORG-ALFA').click();
    await page.getByTestId('query-availability-btn').click();
    await expect(page.getByTestId('availability-windows-panel')).toBeVisible();

    await page.getByTestId('pick-window-0').click();
    await page.getByTestId('composer-add-line').click();

    // Provocar error de validación de campo en línea 2 (lines[1].startAt) -> 400 / 100001
    await page.getByTestId('composer-line-1-start').fill('2026-12-10T23:00:00Z');
    await page.getByTestId('composer-line-1-end').fill('2026-12-10T23:30:00Z');
    await page.getByTestId('composer-submit').click();

    await expect(page.getByTestId('composer-alert')).toContainText('100001');
    await expect(page.getByTestId('line-1-start-err')).toBeVisible();
    await expect(page.getByTestId('composer-line-1-start')).toHaveAttribute('aria-invalid', 'true');

    // Corregir línea 2 y confirmar reserva compuesta heterogénea de 2 líneas
    await page.getByTestId('composer-line-0-start').fill('2026-12-10T13:00:00Z');
    await page.getByTestId('composer-line-0-end').fill('2026-12-10T14:00:00Z');
    await page.getByTestId('composer-line-1-start').fill('2026-12-10T16:00:00Z');
    await page.getByTestId('composer-line-1-end').fill('2026-12-10T17:00:00Z');
    await page.getByTestId('composer-submit').click();

    await expect(page.getByTestId('my-reservations-list')).toBeVisible();
    const cards = page.locator('[data-testid^="reservation-card-"]');
    const initialCount = await cards.count();
    expect(initialCount).toBeGreaterThanOrEqual(2);

    // Modificar la reserva recién creada (primera tarjeta)
    const firstCardTestId = await cards.first().getAttribute('data-testid');
    const reservationId = firstCardTestId!.replace('reservation-card-', '');

    await page.getByTestId(`modify-res-${reservationId}`).click();
    await page.getByTestId('modify-line-0-start').fill('2026-12-10T12:00:00Z');
    await page.getByTestId('modify-line-0-end').fill('2026-12-10T13:00:00Z');
    await page.getByTestId('confirm-modify-btn').click();

    await expect(page.getByTestId(`reservation-card-${reservationId}`)).toContainText('Confirmada');

    // Consultar histórico inmutable
    await page.getByTestId(`history-res-${reservationId}`).click();
    await expect(page.getByTestId('reservation-history-panel')).toContainText('MODIFIED');

    // Cancelar la reserva
    await page.getByTestId(`cancel-res-${reservationId}`).click();
    await expect(page.getByTestId(`reservation-card-${reservationId}`)).toContainText('Cancelada');
  });

  test('TT-061 [EXP-01]: selector visual de plazas (capacity >= 1), decremento dinámico de remainingCapacity y rechazo 400502', async ({
    page,
  }) => {
    await page.goto('http://org-alfa.localhost:4173');
    await page.getByLabel('Correo electrónico').fill('cliente@org-alfa.es');
    await page.getByLabel('Contraseña').fill('Password123!');
    await page.getByTestId('app-login-submit').click();

    await expect(page.getByTestId('catalog-resource-COWORK-ORG-ALFA')).toBeVisible();
    await page.getByTestId('availability-btn-COWORK-ORG-ALFA').click();
    await page.getByTestId('query-availability-btn').click();

    await expect(page.getByTestId('window-capacity-1')).toContainText('5 / 5');
    await page.getByTestId('capacity-units-input-1').fill('3');
    await page.getByTestId('pick-window-1').click();

    await expect(page.getByTestId('composer-line-0-units')).toHaveValue('3');
    await page.getByTestId('composer-submit').click();

    await expect(page.getByTestId('my-reservations-list')).toContainText('3 plaza(s)');

    // Re-consultar disponibilidad -> deben quedar 2 / 5 plazas libres
    await page.getByTestId('nav-tab-catalog').click();
    await page.getByTestId('availability-btn-COWORK-ORG-ALFA').click();
    await page.getByTestId('query-availability-btn').click();
    await expect(page.getByTestId('window-capacity-1')).toContainText('2 / 5');

    // Seleccionar 2 plazas y forzar exceso manual (4 > 2) en compositor -> error 400502
    await page.getByTestId('capacity-units-input-1').fill('2');
    await page.getByTestId('pick-window-1').click();
    const lastIdx = (await page.locator('[data-testid^="composer-line-"][data-testid$="-units"]').count()) - 1;
    await page.getByTestId(`composer-line-${lastIdx}-units`).fill('4');
    await page.getByTestId('composer-submit').click();

    await expect(page.getByTestId('composer-alert')).toContainText('400502');
  });
});
