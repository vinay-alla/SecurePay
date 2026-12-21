import { useState } from 'react';
import { Button, ErrorBanner, Field, Input, Modal, Notice } from './ui.jsx';
import { api, money } from '../services/api.js';

const CHECKOUT_URL = 'https://checkout.razorpay.com/v1/checkout.js';
let checkoutScript = null;

/** Loads Razorpay Checkout once, only when someone actually pays by card. */
export function loadCheckout() {
  if (window.Razorpay) return Promise.resolve(window.Razorpay);
  if (!checkoutScript) {
    checkoutScript = new Promise((resolve, reject) => {
      const s = document.createElement('script');
      s.src = CHECKOUT_URL;
      s.async = true;
      s.onload = () => resolve(window.Razorpay);
      s.onerror = () => { checkoutScript = null; reject(new Error('Could not load the card payment window. Check your connection.')); };
      document.head.appendChild(s);
    });
  }
  return checkoutScript;
}

/**
 * Add money by card through Razorpay in TEST MODE: no real card is charged. The amount is fixed by the order the
 * server creates; the server credits the wallet only after Razorpay itself confirms the payment.
 */
export default function CardTopUpDialog({ account, config, user, onClose, onDone }) {
  const [amount, setAmount] = useState('');
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState(null);

  const pay = async (e) => {
    e.preventDefault();
    setError(null);
    setBusy(true);
    try {
      const [order, Razorpay] = await Promise.all([
        api('/topups', { method: 'POST', idempotent: true, body: { accountId: account.id, amount } }),
        loadCheckout(),
      ]);
      await new Promise((resolve) => {
        const checkout = new Razorpay({
          key: order.keyId,
          order_id: order.orderId,
          amount: Math.round(Number(order.amount) * 100),
          currency: order.currency,
          name: 'SecurePay',
          description: `Add money to ${account.accountNumber} (test mode)`,
          prefill: { name: user?.fullName, email: user?.email },
          theme: { color: '#4f46e5' },
          handler: async (r) => {
            try {
              const done = await api(`/topups/${order.id}/confirm`, { method: 'POST', body: {
                razorpayOrderId: r.razorpay_order_id, razorpayPaymentId: r.razorpay_payment_id, razorpaySignature: r.razorpay_signature } });
              setResult(done);
              if (done.status === 'PAID') onDone();
            } catch (err) {
              setError(err);
            }
            resolve();
          },
          modal: { ondismiss: resolve },
        });
        checkout.on('payment.failed', (r) => setError(new Error(r?.error?.description || 'The card payment failed.')));
        checkout.open();
      });
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal title="Add money by card" onClose={onClose}>
      <p className="-mt-2 mb-4 text-sm text-slate-500 tabular">{account.accountNumber}</p>
      {result ? (
        <div className="space-y-4">
          <Notice tone={result.status === 'PAID' ? 'success' : 'danger'}>
            {result.status === 'PAID' ? `${money(result.amount)} was added to your account.` : result.failureReason || 'The payment was not completed.'}
          </Notice>
          <Button className="w-full" onClick={onClose}>Done</Button>
        </div>
      ) : (
        <form onSubmit={pay} className="space-y-4">
          <Notice tone="warning">Razorpay <b>test mode</b>: no real money moves. Use one of Razorpay&apos;s published test cards or test UPI IDs.</Notice>
          <ErrorBanner error={error} />
          <Field label="Amount (INR)" error={error?.fieldErrors?.amount} hint={`Between ${money(config.min)} and ${money(config.max)}`}>
            <Input type="number" min={config.min} max={config.max} step="0.01" required value={amount} onChange={(e) => setAmount(e.target.value)} />
          </Field>
          <Button type="submit" className="w-full" icon="card" busy={busy}>Pay {amount ? money(amount) : ''} by card</Button>
        </form>
      )}
    </Modal>
  );
}
