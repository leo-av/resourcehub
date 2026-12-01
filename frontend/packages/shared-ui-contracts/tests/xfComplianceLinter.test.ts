import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { auditXfFrontendApp } from '../src/xf-linter/checkXfCompliance.ts';

async function createMinimalValidXfApp(rootDir: string): Promise<void> {
  const dirs = [
    'src/api/base',
    'src/api/logic/gui',
    'src/api/structs',
    'src/api/utils',
    'src/business/base',
    'src/business/logic/instance',
    'src/business/structs',
    'src/business/utils',
    'src/repository/base',
    'src/repository/logic/remote',
    'src/repository/structs',
    'src/repository/utils',
  ];
  for (const dir of dirs) {
    await fs.mkdir(path.join(rootDir, dir), { recursive: true });
  }
  await fs.writeFile(path.join(rootDir, 'src/repository/R.ts'), 'export const R = { init() {}, terminate() {} };\n');
  await fs.writeFile(path.join(rootDir, 'src/business/B.ts'), 'export const B = { init() {}, terminate() {} };\n');
  await fs.writeFile(path.join(rootDir, 'src/api/A.ts'), 'export const A = { init() {}, terminate() {} };\n');
  await fs.writeFile(
    path.join(rootDir, 'src/XF.ts'),
    "import { R } from './repository/R'; import { B } from './business/B'; import { A } from './api/A'; export const XF = { init() { R.init(); B.init(); A.init(); }, terminate() { A.terminate(); B.terminate(); R.terminate(); } };\n"
  );
  await fs.writeFile(
    path.join(rootDir, 'src/business/logic/instance/SampleBusiness.ts'),
    'export class SampleBusiness {}\n'
  );
  await fs.writeFile(
    path.join(rootDir, 'src/business/structs/SampleException.ts'),
    'export class SampleException extends Error {}\n'
  );
  await fs.writeFile(
    path.join(rootDir, 'src/api/logic/gui/SampleView.tsx'),
    "import { B } from '../../../business/B'; export function SampleView() { return B; }\n"
  );
}

test('PRU-02: acepta una aplicación TypeScript Frontend XF conforme (0 violaciones)', async () => {
  const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'xf-valid-'));
  try {
    await createMinimalValidXfApp(tmpDir);
    const violations = await auditXfFrontendApp(tmpDir);
    assert.deepEqual(violations, []);
  } finally {
    await fs.rm(tmpDir, { recursive: true, force: true });
  }
});

test('PRU-02: rechaza violaciones XF críticas (api -> repository, sufijo DTO, React en business)', async () => {
  const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), 'xf-invalid-'));
  try {
    await createMinimalValidXfApp(tmpDir);
    await fs.writeFile(
      path.join(tmpDir, 'src/business/structs/ReservationDTO.ts'),
      'export interface ReservationDTO { id: string; }\n'
    );
    await fs.writeFile(
      path.join(tmpDir, 'src/api/logic/gui/BrokenView.tsx'),
      "import { R } from '../../../repository/R'; export function BrokenView() { return R; }\n"
    );
    await fs.writeFile(
      path.join(tmpDir, 'src/business/logic/instance/LeakyBusiness.ts'),
      "import React from 'react'; export class LeakyBusiness { ref = React; }\n"
    );

    const violations = await auditXfFrontendApp(tmpDir);
    const rules = violations.map((v) => v.rule);
    assert.ok(rules.includes('struct-naming'));
    assert.ok(rules.includes('api-layering-no-repository'));
    assert.ok(rules.includes('business-no-ui-framework'));
  } finally {
    await fs.rm(tmpDir, { recursive: true, force: true });
  }
});

test('PRU-02 [TT-036..042]: las aplicaciones reales web-cliente y backoffice cumplen XF con 0 violaciones', async () => {
  const webClienteRoot = path.resolve(import.meta.dirname, '../../../apps/web-cliente');
  const backOfficeRoot = path.resolve(import.meta.dirname, '../../../apps/backoffice');

  assert.deepEqual(await auditXfFrontendApp(webClienteRoot), []);
  assert.deepEqual(await auditXfFrontendApp(backOfficeRoot), []);
});

