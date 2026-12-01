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
});
