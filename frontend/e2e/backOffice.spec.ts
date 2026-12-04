import { test, expect } from '@playwright/test';

test.describe('EXP-02 BackOffice (TT-040, TT-041, TT-042 — AMB-02 y AMB-03)', () => {
  test('TT-040 [AMB-02 AC-022]: Profesional accede a Workspace, NO ve Consola y cancela sesión en cascada', async ({
    page,
  }) => {
    await page.goto('http://org-alfa.localhost:4174/?mode=workspace');

    await page.getByLabel('Correo profesional').fill('pro@org-alfa.es');
    await page.getByLabel('Contraseña').fill('Password123!');
    await page.getByTestId('ws-login-submit').click();

    await expect(page.getByTestId('ws-person-resource-label')).toContainText('Dra. Organización Alfa');
    await expect(page.getByTestId('ws-scope-guard-notice')).toBeVisible();
    await expect(page.getByTestId('tab-console-users')).toHaveCount(0);
    await expect(page.getByTestId('tab-console-catalog')).toHaveCount(0);

    await page.getByTestId('ws-open-cancel-modal').click();
    await page.getByTestId('ws-confirm-cancel-session').click();

    await expect(page.getByTestId('ws-agenda-alert')).toContainText('reservas liberadas');
    await expect(page.getByTestId('ws-agenda-empty')).toBeVisible();
  });

  test('TT-041 + TT-042 [AMB-03]: MG solo lectura vs AD mutación usuarios, 5 naturalezas, horarios, bloqueos, reserva asistida hidratada y auditoría', async ({
    page,
  }) => {
    await page.goto('http://org-alfa.localhost:4174/?mode=console');

    // 1. Login MG: verificación de solo lectura sobre usuarios
    await page.getByLabel('Correo de gestión').fill('mg@org-alfa.es');
    await page.getByLabel('Contraseña').fill('Password123!');
    await page.getByTestId('console-login-submit').click();

    await expect(page.getByTestId('console-readonly-notice')).toBeVisible();
    await expect(page.getByTestId('console-create-user-form')).toHaveCount(0);
    await page.getByTestId('console-logout-btn').click();

    // 2. Login AD: alta de usuario + catálogo + horarios/bloqueos + reserva asistida + auditoría
    await page.getByLabel('Correo de gestión').fill('admin@org-alfa.es');
    await page.getByLabel('Contraseña').fill('Password123!');
    await page.getByTestId('console-login-submit').click();

    await expect(page.getByTestId('console-create-user-form')).toBeVisible();
    await page.getByTestId('create-user-fullname').fill('Paciente Nuevo');
    await page.getByTestId('create-user-email').fill('paciente.nuevo@org-alfa.es');
    await page.getByTestId('create-user-submit').click();
    await expect(page.getByTestId('user-row-paciente.nuevo@org-alfa.es')).toBeVisible();

    // Catálogo 5 naturalezas (D-10) + cambio estado AVAILABLE/DISABLED
    await page.getByTestId('tab-console-catalog').click();
    await page.getByTestId('rt-code-input').fill('BOX-CUSTOM');
    await page.getByTestId('rt-name-input').fill('Boxes Custom');
    await page.getByTestId('rt-nature-select').selectOption('CUSTOM');
    await page.getByTestId('rt-submit-btn').click();

    await page.getByTestId('res-code-input').fill('BOX-01');
    await page.getByTestId('res-name-input').fill('Box Diagnóstico 01');
    await page.getByTestId('res-submit-btn').click();
    await expect(page.getByTestId('console-res-row-BOX-01')).toBeVisible();

    await page.getByTestId('toggle-status-BOX-01').click();
    await expect(page.getByTestId('console-res-row-BOX-01')).toContainText('DISABLED');

    // Horarios, excepciones y bloqueos base + liberación
    await page.getByTestId('tab-console-schedules').click();
    await page.getByTestId('save-schedule-btn').click();
    await expect(page.getByTestId('sched-alert')).toContainText('Horario semanal');
    await page.getByTestId('save-exception-btn').click();
    await expect(page.getByTestId('sched-alert')).toContainText('Excepción');
    await page.getByTestId('create-block-btn').click();
    await expect(page.getByTestId('console-blocks-list')).toContainText('ACTIVO');
    await page.locator('[data-testid^="release-block-"]').first().click();
    await expect(page.getByTestId('console-blocks-list')).toContainText('LIBERADO');

    // Reserva asistida (holder != requester) con hidratación DTD-005
    await page.getByTestId('tab-console-assisted').click();
    await page.getByTestId('assisted-submit-btn').click();
    await expect(page.getByTestId('assisted-alert')).toContainText('confirmada');
    await expect(page.getByTestId('assisted-reservations-table')).toContainText('Admin Organización Alfa');

    // Auditoría
    await page.getByTestId('tab-console-audit').click();
    await expect(page.getByTestId('audit-logs-table')).toContainText('ASSISTED_RESERVATION_CREATE');
  });

  test('TT-061 + TT-062 + TT-063 [AMB-03]: selector de plazas asistido, árbol ltree (ciclo 500303) y diálogo D-44 de bloqueo forzado', async ({
    page,
  }) => {
    await page.goto('http://org-alfa.localhost:4174/?mode=console');

    await page.getByLabel('Correo de gestión').fill('admin@org-alfa.es');
    await page.getByLabel('Contraseña').fill('Password123!');
    await page.getByTestId('console-login-submit').click();

    // TT-062: Árbol jerárquico padre-hijo (ltree)
    await page.getByTestId('tab-console-catalog').click();
    await page.getByTestId('res-code-input').fill('PAB-01');
    await page.getByTestId('res-name-input').fill('Pabellón Central');
    await page.getByTestId('res-submit-btn').click();
    await expect(page.getByTestId('tree-depth-PAB-01')).toContainText('0/3');

    const parentOptionValue = await page
      .locator('[data-testid="res-parent-select"] option', { hasText: 'PAB-01' })
      .getAttribute('value');
    await page.getByTestId('res-parent-select').selectOption(parentOptionValue!);
    await page.getByTestId('res-code-input').fill('PISTA-01');
    await page.getByTestId('res-name-input').fill('Pista Norte 01');
    await page.getByTestId('res-submit-btn').click();

    await expect(page.getByTestId('tree-depth-PISTA-01')).toContainText('1/3');

    // Inspeccionar familia y provocar ciclo inválido 500303 (PAB-01 -> hijo PISTA-01)
    await page.getByTestId('tree-select-PISTA-01').click();
    await page.getByTestId('hierarchy-inspect-btn').click();
    await expect(page.getByTestId('hierarchy-family-panel')).toContainText('PAB-01');

    await page.getByTestId('tree-select-PAB-01').click();
    const childOptionValue = await page
      .locator('[data-testid="hierarchy-parent-select"] option', { hasText: 'PISTA-01' })
      .getAttribute('value');
    await page.getByTestId('hierarchy-parent-select').selectOption(childOptionValue!);
    await page.getByTestId('hierarchy-move-btn').click();
    await expect(page.getByTestId('hierarchy-alert')).toContainText('500303');

    // TT-061: Reserva asistida consultando plazas disponibles en COWORK + creando conflicto en PISTA-01
    await page.getByTestId('tab-console-assisted').click();
    const coworkValue = await page
      .locator('[data-testid="assisted-resource-select"] option', { hasText: 'COWORK-ORG-ALFA' })
      .getAttribute('value');
    await page.getByTestId('assisted-resource-select').selectOption(coworkValue!);
    await page.getByTestId('assisted-check-capacity-btn').click();
    await expect(page.getByTestId('assisted-window-cap-0')).toContainText('5 / 5 plazas libres');
    await page.getByTestId('assisted-units-input').fill('2');
    await page.getByTestId('assisted-pick-window-0').click();
    await page.getByTestId('assisted-submit-btn').click();
    await expect(page.getByTestId('assisted-alert')).toContainText('2 plaza(s)');

    // Crear reserva sobre PISTA-01 para colisionar en bloqueo D-44
    const pistaValue = await page
      .locator('[data-testid="assisted-resource-select"] option', { hasText: 'PISTA-01' })
      .getAttribute('value');
    await page.getByTestId('assisted-resource-select').selectOption(pistaValue!);
    await page.locator('#ab-start').fill('2026-12-12T14:00:00Z');
    await page.locator('#ab-end').fill('2026-12-12T15:00:00Z');
    await page.getByTestId('assisted-units-input').fill('1');
    await page.getByTestId('assisted-submit-btn').click();
    await expect(page.getByTestId('assisted-alert')).toContainText('confirmada');

    // TT-063: Diálogo D-44 previsualiza conflictos y cancela atómicamente tras confirmación forzada
    await page.getByTestId('tab-console-schedules').click();
    await page.getByTestId('sched-resource-select').selectOption(pistaValue!);
    await page.getByTestId('block-start-input').fill('2026-12-12T14:00:00Z');
    await page.getByTestId('block-end-input').fill('2026-12-12T15:00:00Z');
    await page.getByTestId('block-reason-input').fill('Reparación urgente pista');
    await page.getByTestId('create-block-btn').click();

    await expect(page.getByTestId('forced-block-dialog')).toBeVisible();
    await expect(page.getByTestId('forced-block-conflict-count')).toContainText('1');
    await page.getByTestId('forced-block-confirm-btn').click();

    await expect(page.getByTestId('forced-block-dialog')).toHaveCount(0);
    await expect(page.getByTestId('sched-alert')).toContainText('1 reserva(s) cancelada(s)');
    await expect(page.getByTestId('console-blocks-list')).toContainText('FORZADO (D-44)');
  });
});
