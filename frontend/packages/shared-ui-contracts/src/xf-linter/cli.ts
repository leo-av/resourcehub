import path from 'node:path';
import { fileURLToPath } from 'node:url';
import fs from 'node:fs/promises';
import { auditXfFrontendApp } from './checkXfCompliance.ts';

async function main(): Promise<void> {
  const currentDir = path.dirname(fileURLToPath(import.meta.url));
  const frontendRoot = path.resolve(currentDir, '../../../..');
  const appsDir = path.join(frontendRoot, 'apps');

  const entries = await fs.readdir(appsDir, { withFileTypes: true }).catch(() => []);
  const appDirs = entries.filter((e) => e.isDirectory()).map((e) => path.join(appsDir, e.name));

  let totalViolations = 0;
  for (const appDir of appDirs) {
    const appName = path.basename(appDir);
    const violations = await auditXfFrontendApp(appDir);
    if (violations.length === 0) {
      console.log(`[PRU-02 XF LINT PASS] ${appName}: 0 violaciones.`);
    } else {
      totalViolations += violations.length;
      for (const v of violations) {
        console.error(`[PRU-02 XF VIOLATION] ${appName}/${v.file} [${v.rule}]: ${v.message}`);
      }
    }
  }

  if (totalViolations > 0) {
    process.exit(1);
  }
}

void main();
