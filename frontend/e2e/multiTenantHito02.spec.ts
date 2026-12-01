import { test, expect } from '@playwright/test';

test.describe('TT-043 [HITO-02 — PRU-06 / PRU-07 / PRU-08] Certificación Multi-Tenant SPAs', () => {
  test('WebCliente y BackOffice operan simultáneamente sobre org-alfa y org-beta con aislamiento total', async ({
    browser,
  }) => {
    const alfaContext = await browser.newContext();
    const betaContext = await browser.newContext();

    try {
      const alfaBackOffice = await alfaContext.newPage();
      const betaWebCliente = await betaContext.newPage();

      // 1. Admin org-alfa crea recurso exclusivo en Consola BackOffice (org-alfa.localhost)
      await alfaBackOffice.goto('http://org-alfa.localhost:4174/?mode=console');
      await expect(alfaBackOffice.getByTestId('bo-tenant-host-badge')).toContainText('org-alfa.localhost');

      await alfaBackOffice.getByLabel('Correo de gestión').fill('admin@org-alfa.es');
      await alfaBackOffice.getByLabel('Contraseña').fill('Password123!');
      await alfaBackOffice.getByTestId('console-login-submit').click();

      await alfaBackOffice.getByTestId('tab-console-catalog').click();
      await alfaBackOffice.getByTestId('res-code-input').fill('ALFA-EXCLUSIVO');
      await alfaBackOffice.getByTestId('res-name-input').fill('Recurso Exclusivo Alfa');
      await alfaBackOffice.getByTestId('res-submit-btn').click();
      await expect(alfaBackOffice.getByTestId('console-res-row-ALFA-EXCLUSIVO')).toBeVisible();

      // 2. Simultáneamente cliente org-beta entra en WebCliente (org-beta.localhost)
      await betaWebCliente.goto('http://org-beta.localhost:4173');
      await expect(betaWebCliente.getByTestId('tenant-host-badge')).toContainText('org-beta.localhost');

      await betaWebCliente.getByLabel('Correo electrónico').fill('cliente@org-beta.es');
      await betaWebCliente.getByLabel('Contraseña').fill('Password123!');
      await betaWebCliente.getByTestId('app-login-submit').click();

      // 3. Aislamiento cross-tenant: Beta ve su propio catálogo y 0 elementos de Alfa
      await expect(betaWebCliente.getByTestId('catalog-resource-SALA-ORG-BETA')).toBeVisible();
      await expect(betaWebCliente.getByTestId('catalog-resource-ALFA-EXCLUSIVO')).toHaveCount(0);
      await expect(betaWebCliente.getByTestId('catalog-resource-SALA-ORG-ALFA')).toHaveCount(0);
    } finally {
      await alfaContext.close();
      await betaContext.close();
    }
  });
});
