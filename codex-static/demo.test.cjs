const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { runInNewContext } = require('node:vm');

test('a payment affects the example balance only after confirmation; reset permits another review', () => {
  const elements = new Map();
  const element = (id) => {
    if (!elements.has(id)) elements.set(id, {
      hidden: true, disabled: false, innerHTML: '', textContent: '', firstChild: { textContent: '' },
      classList: { toggle() {} }, handlers: {}, addEventListener(event, callback) { this.handlers[event] = callback; }, focus() {},
    });
    return elements.get(id);
  };
  runInNewContext(readFileSync(__dirname + '/demo.js', 'utf8'), {
    document: { getElementById: element, querySelector: element },
  });
  const confirm = element('confirm-payment');
  const reset = element('reset-demo');
  assert.equal(confirm.hidden, false);
  reset.handlers.click();
  assert.match(element('demo-balance').innerHTML, /24,180/);
  assert.match(element('pending-amount').textContent, /not counted/);
  confirm.handlers.click();
  assert.match(element('demo-balance').innerHTML, /22,930/);
  assert.equal(element('pending-title').textContent, 'All clear');
  assert.equal(confirm.disabled, true);
  confirm.handlers.click();
  assert.match(element('demo-balance').innerHTML, /22,930/);
  reset.handlers.click();
  assert.match(element('demo-balance').innerHTML, /24,180/);
  assert.equal(confirm.disabled, false);
  assert.equal(element('draft-status-text').textContent, 'Needs review');
});
