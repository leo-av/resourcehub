import test from 'node:test';
import assert from 'node:assert/strict';
import {
  ContractValidationException,
  formatMoneyMinor,
  resolveErrorMessage,
  resolveMessage,
} from '../src/index.ts';

test('OPEN-12 / MRD-007: diccionario es.json resuelve textos UI en español y fallbacks de códigos FFMMCC', () => {
  assert.equal(resolveMessage('app.title'), 'ResourceHub — Portal de Reservas');
  assert.equal(resolveMessage('backoffice.title'), 'ResourceHub — BackOffice');
  assert.equal(resolveMessage('common.actions.cancel'), 'Cancelar');
  assert.ok(resolveErrorMessage(400501).includes('ocupada'));
  assert.ok(resolveErrorMessage(200005).includes('operativa'));
  assert.ok(resolveErrorMessage(300001).includes('no encontrado'));
});

test('INC-011 / RNF-MANT-001: formatMoneyMinor formatea enteros sin aritmética flotante y rechaza decimales', () => {
  const formatted = formatMoneyMinor(1250, 'EUR');
  assert.match(formatted, /12,50/);
  assert.throws(
    () => formatMoneyMinor(12.5, 'EUR'),
    (err: unknown) => err instanceof ContractValidationException
  );
});
