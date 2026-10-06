const confirmButton = document.getElementById('confirm-payment');
const resetButton = document.getElementById('reset-demo');
const ledger = document.getElementById('demo-ledger');
const draftStatus = document.getElementById('draft-status');

function renderDemo(confirmed) {
  document.getElementById('demo-balance').innerHTML = confirmed ? '₱22,930<span>.00</span>' : '₱24,180<span>.00</span>';
  document.getElementById('pending-title').textContent = confirmed ? 'All clear' : '1 payment to review';
  document.getElementById('pending-amount').textContent = confirmed ? 'No pending payments' : '−₱1,250.00 · not counted';
  document.getElementById('draft-status-text').textContent = confirmed ? 'Confirmed by you' : 'Needs review';
  document.querySelector('.receipt-footnote').textContent = confirmed ? 'Now counted in your balance.' : 'Nothing counted yet.';
  ledger.classList.toggle('is-confirmed', confirmed);
  draftStatus.classList.toggle('is-confirmed', confirmed);
  confirmButton.disabled = confirmed;
  confirmButton.firstChild.textContent = confirmed ? 'Payment confirmed ' : 'Confirm this payment ';
  document.getElementById('demo-announcement').textContent = confirmed
    ? 'Example payment confirmed. The balance is now 22,930 pesos. No pending payments.'
    : 'Example reset. The balance is 24,180 pesos. One payment of 1,250 pesos needs review and is not counted.';
}

confirmButton.hidden = false;
resetButton.hidden = false;
confirmButton.addEventListener('click', () => renderDemo(true));
resetButton.addEventListener('click', () => { renderDemo(false); confirmButton.focus({ preventScroll: true }); });
