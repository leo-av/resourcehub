import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const currentDir = path.dirname(fileURLToPath(import.meta.url));
const distDir = path.resolve(currentDir, '../apps/web-cliente/dist');

async function walk(dir) {
  const entries = await fs.readdir(dir, { withFileTypes: true });
  const files = [];
  for (const entry of entries) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      files.push(...(await walk(full)));
    } else {
      files.push(full);
    }
  }
  return files;
}

const FORBIDDEN_PATTERNS = [/\/api\/v1\/workspace/i, /\/api\/v1\/console/i, /\/workspace\//i, /\/console\//i, /WorkspaceAgenda/, /AssistedBooking/];

async function main() {
  const files = await walk(distDir);
  if (files.length === 0) {
    throw new Error(`No hay artefactos compilados en ${distDir}`);
  }
  for (const file of files) {
    if (!file.endsWith('.js') && !file.endsWith('.html') && !file.endsWith('.css')) continue;
    const content = await fs.readFile(file, 'utf8');
    for (const pattern of FORBIDDEN_PATTERNS) {
      if (pattern.test(content)) {
        throw new Error(
          `[PRU-07 TT-039 FAIL] Bundle EXP-01 (${path.basename(file)}) contiene ruta o código prohibido (${pattern})`
        );
      }
    }
  }
  console.log(`[PRU-07 TT-039 PASS] Bundle web-cliente (${files.length} archivos) aislado al 100% en /app (0 referencias a /workspace ni /console).`);
}

await main();
