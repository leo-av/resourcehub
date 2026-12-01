import fs from 'node:fs/promises';
import path from 'node:path';

export interface XfComplianceViolation {
  rule: string;
  file: string;
  message: string;
}

const ALLOWED_LAYERS = new Set(['api', 'business', 'repository']);
const ALLOWED_TOP_FILES = new Set(['XF.ts', 'main.tsx', 'index.css', 'vite-env.d.ts']);
const ALLOWED_TYPES_IN_LAYER = new Set(['base', 'logic', 'structs', 'utils']);
const FORBIDDEN_STRUCT_SUFFIX = /(DTO|Entity|Model)\.(ts|tsx)$/;

async function listFilesRecursive(dir: string): Promise<string[]> {
  const entries = await fs.readdir(dir, { withFileTypes: true });
  const results: string[] = [];
  for (const entry of entries) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...(await listFilesRecursive(full)));
    } else {
      results.push(full);
    }
  }
  return results;
}

function extractImports(source: string): string[] {
  const imports: string[] = [];
  const regex = /(?:from|import)\s+['"]([^'"]+)['"]/g;
  let match: RegExpExecArray | null;
  while ((match = regex.exec(source)) !== null) {
    if (match[1]) {
      imports.push(match[1]);
    }
  }
  return imports;
}

export async function auditXfFrontendApp(appRoot: string): Promise<XfComplianceViolation[]> {
  const violations: XfComplianceViolation[] = [];
  const srcRoot = path.join(appRoot, 'src');

  let topEntries;
  try {
    topEntries = await fs.readdir(srcRoot, { withFileTypes: true });
  } catch {
    violations.push({
      rule: 'no-src-folder',
      file: srcRoot,
      message: 'No existe el directorio src/ en la aplicación XF',
    });
    return violations;
  }

  for (const layer of ALLOWED_LAYERS) {
    const hasLayer = topEntries.some((e) => e.isDirectory() && e.name === layer);
    if (!hasLayer) {
      violations.push({
        rule: `no-${layer}-folder`,
        file: path.join(srcRoot, layer),
        message: `Falta la capa obligatoria src/${layer}/`,
      });
    }
  }

  const hasXf = topEntries.some((e) => e.isFile() && e.name === 'XF.ts');
  if (!hasXf) {
    violations.push({
      rule: 'no-xf-component',
      file: path.join(srcRoot, 'XF.ts'),
      message: 'Falta el componente de ciclo de vida src/XF.ts',
    });
  }

  for (const entry of topEntries) {
    if (entry.isDirectory() && !ALLOWED_LAYERS.has(entry.name)) {
      violations.push({
        rule: 'unknown-folder',
        file: path.join(srcRoot, entry.name),
        message: `Carpeta no permitida en src/: ${entry.name}`,
      });
    } else if (entry.isFile() && !ALLOWED_TOP_FILES.has(entry.name)) {
      violations.push({
        rule: 'unknown-root-file',
        file: path.join(srcRoot, entry.name),
        message: `Archivo suelto no permitido en src/: ${entry.name}`,
      });
    }
  }

  const facadeExpectation: Record<'api' | 'business' | 'repository', string> = {
    api: 'A.ts',
    business: 'B.ts',
    repository: 'R.ts',
  };

  for (const layer of ['api', 'business', 'repository'] as const) {
    const layerDir = path.join(srcRoot, layer);
    let layerEntries;
    try {
      layerEntries = await fs.readdir(layerDir, { withFileTypes: true });
    } catch {
      continue;
    }

    const expectedFacade = facadeExpectation[layer];
    if (!layerEntries.some((e) => e.isFile() && e.name === expectedFacade)) {
      violations.push({
        rule: `missing-facade-${expectedFacade}`,
        file: path.join(layerDir, expectedFacade),
        message: `Falta fachada obligatoria ${layer}/${expectedFacade}`,
      });
    }

    for (const entry of layerEntries) {
      if (entry.isDirectory() && !ALLOWED_TYPES_IN_LAYER.has(entry.name)) {
        violations.push({
          rule: 'unknown-layer-type-folder',
          file: path.join(layerDir, entry.name),
          message: `Subcarpeta desconocida en ${layer}/: ${entry.name}`,
        });
      }
      if (entry.isFile() && entry.name !== expectedFacade) {
        violations.push({
          rule: 'unknown-layer-root-file',
          file: path.join(layerDir, entry.name),
          message: `Solo se permite ${expectedFacade} en raíz de ${layer}/`,
        });
      }
    }
  }

  const allFiles = await listFilesRecursive(srcRoot);
  for (const file of allFiles) {
    const rel = path.relative(srcRoot, file).replace(/\\/g, '/');
    const baseName = path.basename(file);
    if (!file.endsWith('.ts') && !file.endsWith('.tsx')) {
      continue;
    }

    if (rel.includes('/structs/')) {
      if (FORBIDDEN_STRUCT_SUFFIX.test(baseName)) {
        violations.push({
          rule: 'struct-naming',
          file: rel,
          message: `Estructura en structs/ con sufijo prohibido (DTO/Entity/Model): ${baseName}`,
        });
      }
    } else if (rel.includes('/utils/')) {
      if (!baseName.endsWith('Utils.ts')) {
        violations.push({
          rule: 'util-naming',
          file: rel,
          message: `Utilidad en utils/ debe terminar en Utils.ts: ${baseName}`,
        });
      }
    } else if (rel.startsWith('api/logic/gui/')) {
      if (!baseName.endsWith('View.tsx') && !baseName.endsWith('View.ts')) {
        violations.push({
          rule: 'view-naming',
          file: rel,
          message: `Componente en api/logic/gui/ debe terminar en View.tsx/View.ts: ${baseName}`,
        });
      }
    } else if (rel.startsWith('business/logic/')) {
      if (!baseName.endsWith('Business.ts')) {
        violations.push({
          rule: 'business-naming',
          file: rel,
          message: `Componente en business/logic/ debe terminar en Business.ts: ${baseName}`,
        });
      }
    } else if (rel.startsWith('repository/logic/')) {
      if (!baseName.endsWith('Repository.ts')) {
        violations.push({
          rule: 'repository-naming',
          file: rel,
          message: `Componente en repository/logic/ debe terminar en Repository.ts: ${baseName}`,
        });
      }
    }

    const content = await fs.readFile(file, 'utf8');
    const imports = extractImports(content);

    for (const imp of imports) {
      if (rel.startsWith('api/') && (imp.includes('/repository/') || imp.endsWith('/repository/R') || imp.endsWith('/repository/R.ts'))) {
        violations.push({
          rule: 'api-layering-no-repository',
          file: rel,
          message: `Capa api/ no puede importar capa repository/: '${imp}'`,
        });
      }

      if (rel.startsWith('business/')) {
        if (imp.includes('/api/') || imp.endsWith('/api/A') || imp.endsWith('/api/A.ts')) {
          violations.push({
            rule: 'business-layering-no-api',
            file: rel,
            message: `Capa business/ no puede importar capa api/: '${imp}'`,
          });
        }
        if (imp === 'react' || imp.startsWith('react/') || imp === 'react-dom' || imp.startsWith('react-dom/')) {
          violations.push({
            rule: 'business-no-ui-framework',
            file: rel,
            message: `Capa business/ debe permanecer independiente del framework UI (${imp})`,
          });
        }
      }

      if (rel.startsWith('repository/')) {
        if (
          imp.includes('/business/') ||
          imp.endsWith('/business/B') ||
          imp.endsWith('/business/B.ts') ||
          imp.includes('/api/') ||
          imp.endsWith('/api/A') ||
          imp.endsWith('/api/A.ts')
        ) {
          violations.push({
            rule: 'repository-layering-strict',
            file: rel,
            message: `Capa repository/ no puede depender de business/ ni api/: '${imp}'`,
          });
        }
        if (imp === 'react' || imp.startsWith('react/')) {
          violations.push({
            rule: 'repository-no-ui-framework',
            file: rel,
            message: `Capa repository/ debe permanecer independiente de React (${imp})`,
          });
        }
      }
    }
  }

  return violations;
}
