import { expect, test } from '@playwright/test';

const BACKOFFICE_ALFA = 'http://org-alfa.localhost:4174';
const PLATFORM_HOST = 'http://platform.localhost:4174';

test.describe('EXP-02 Platform Web Console & AMB-03 Organization Settings (TT-050 & TT-051)', () => {
  test('DTD-001 host isolation blocks platform mode on tenant host', async ({ page }) => {
    await page.goto(`${BACKOFFICE_ALFA}/?mode=platform`);

    const guardBanner = page.getByTestId('platform-host-guard-error');
    await expect(guardBanner).toBeVisible();
    await expect(guardBanner).toContainText('200003');
    await expect(page.getByTestId('platform-login-submit')).toHaveCount(0);
  });

  test('CU-ORG-001: ACT-PA logs in on platform.localhost, creates org, resumes failed provisioning, toggles lifecycle, and checks platform audit', async ({
    page,
  }) => {
    await page.goto(PLATFORM_HOST);

    await expect(page.getByTestId('bo-tenant-host-badge')).toContainText('platform.localhost');
    await page.getByTestId('platform-email-input').fill('pa@resourcehub.app');
    await page.getByTestId('platform-password-input').fill('Platform2026!');
    await page.getByTestId('platform-login-submit').click();

    await expect(page.getByTestId('platform-orgs-table')).toBeVisible();
    await expect(page.getByTestId('platform-org-row-org-alfa')).toBeVisible();
    await expect(page.getByTestId('platform-org-row-org-beta')).toBeVisible();

    await page.getByTestId('platform-org-slug-input').fill('org-gamma-retry');
    await page.getByTestId('platform-org-name-input').fill('Clínica Gamma');
    await page.getByTestId('platform-org-tz-input').fill('America/Bogota');
    await page.getByTestId('platform-org-admin-email-input').fill('admin@gamma.es');
    await page.getByTestId('platform-org-admin-name-input').fill('Admin Gamma');
    await page.getByTestId('platform-org-admin-secret-input').fill('GammaPass2026!');
    await page.getByTestId('platform-create-org-submit').click();

    await expect(page.getByTestId('provisioning-stepper')).toBeVisible();
    await expect(page.getByTestId('platform-detail-status')).toHaveText('PROVISIONING');
    await expect(page.getByTestId('step-status-RUN_TENANT_MIGRATIONS')).toHaveText('FAILED');
    await expect(page.getByTestId('resume-provisioning-btn')).toBeVisible();

    await page.getByTestId('resume-provisioning-btn').click();
    await expect(page.getByTestId('platform-detail-status')).toHaveText('ACTIVE');
    await expect(page.getByTestId('step-status-RUN_TENANT_MIGRATIONS')).toHaveText('COMPLETED');
    await expect(page.getByTestId('step-status-FINALIZE_ACTIVE')).toHaveText('COMPLETED');
    await expect(page.getByTestId('resume-provisioning-btn')).toHaveCount(0);

    await page.getByTestId('org-suspend-org-gamma-retry').click();
    await expect(page.getByTestId('org-status-org-gamma-retry')).toHaveText('SUSPENDED');

    await page.getByTestId('org-reactivate-org-gamma-retry').click();
    await expect(page.getByTestId('org-status-org-gamma-retry')).toHaveText('ACTIVE');

    await page.getByTestId('tab-platform-audit').click();
    const auditTable = page.getByTestId('platform-audit-table');
    await expect(auditTable).toBeVisible();
    await expect(auditTable).toContainText('ORGANIZATION_PROVISION_RESUME');
    await expect(auditTable).toContainText('ORGANIZATION_SUSPEND');
    await expect(auditTable).toContainText('ORGANIZATION_REACTIVATE');

    await page.getByTestId('platform-logout-btn').click();
    await expect(page.getByTestId('platform-login-submit')).toBeVisible();
  });

  test('RF-ORG-004: AMB-03 settings is read-only for ACT-MG and editable with persistence for ACT-AD', async ({
    page,
  }) => {
    await page.goto(BACKOFFICE_ALFA);

    await page.locator('#console-email').fill('mg@org-alfa.es');
    await page.locator('#console-password').fill('Password123!');
    await page.getByTestId('console-login-submit').click();

    await page.getByTestId('tab-console-settings').click();
    await expect(page.getByTestId('settings-readonly-notice')).toBeVisible();
    await expect(page.getByTestId('settings-timezone-input')).toBeDisabled();
    await expect(page.getByTestId('settings-save-btn')).toBeDisabled();

    await page.getByTestId('console-logout-btn').click();
    await page.locator('#console-email').fill('admin@org-alfa.es');
    await page.locator('#console-password').fill('Password123!');
    await page.getByTestId('console-login-submit').click();

    await page.getByTestId('tab-console-settings').click();
    await expect(page.getByTestId('settings-readonly-notice')).toHaveCount(0);
    await expect(page.getByTestId('settings-timezone-input')).toBeEnabled();

    await page.getByTestId('settings-timezone-input').fill('America/Mexico_City');
    await page.getByTestId('settings-currency-input').fill('MXN');
    await page.getByTestId('settings-max-depth-input').fill('5');
    await page.getByTestId('settings-save-btn').click();

    await expect(page.getByTestId('settings-success-alert')).toBeVisible();

    await page.getByTestId('tab-console-audit').click();
    await expect(page.getByTestId('audit-logs-table')).toContainText('ORG_SETTINGS_UPDATE');

    await page.getByTestId('tab-console-settings').click();
    await expect(page.getByTestId('settings-timezone-input')).toHaveValue('America/Mexico_City');
    await expect(page.getByTestId('settings-currency-input')).toHaveValue('MXN');
    await expect(page.getByTestId('settings-max-depth-input')).toHaveValue('5');
  });
});
