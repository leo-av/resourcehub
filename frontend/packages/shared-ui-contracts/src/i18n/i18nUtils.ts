import esDictionary from './es.json' with { type: 'json' };

type DictionaryNode = string | { [key: string]: DictionaryNode };

function lookupPath(root: DictionaryNode, key: string): string | undefined {
  const segments = key.split('.');
  let current: DictionaryNode | undefined = root;
  for (const segment of segments) {
    if (typeof current !== 'object' || current === null || !(segment in current)) {
      return undefined;
    }
    current = (current as Record<string, DictionaryNode>)[segment];
  }
  return typeof current === 'string' ? current : undefined;
}

export function resolveMessage(key: string): string {
  return lookupPath(esDictionary as DictionaryNode, key) ?? key;
}

export function resolveErrorMessage(code: number, serverMessage?: string): string {
  if (serverMessage && serverMessage.trim().length > 0) {
    return serverMessage;
  }
  const byCode = lookupPath(esDictionary as DictionaryNode, `common.errors.${code}`);
  if (byCode) {
    return byCode;
  }
  return resolveMessage('common.errors.900001');
}

export function getSpanishDictionary(): typeof esDictionary {
  return esDictionary;
}
