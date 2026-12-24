import QRCode from 'qrcode';
import { useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import Icon from '../../components/icons.jsx';
import { Button, Card, ErrorBanner, Field, Input, Loading, Notice, PageHeader, Select, Tabs } from '../../components/ui.jsx';
import { useAuth } from '../../context/AuthContext.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useT } from '../../context/Preferences.jsx';
import { api, money } from '../../services/api.js';

/**
 * QR payload format: securepay://pay?pa=asha@securepay&name=Asha&amount=250.00&note=Lunch
 * (older codes use to=SP0123456789). Parsing is strict: only a Pay ID or an SP account number, an optional
 * amount with up to 2 decimals and a short note are accepted, and the payer always sees the verified name,
 * any scam warnings and the amount on the Pay screen before entering their PIN.
 */
export function parsePayload(text) {
  try {
    const url = new URL(text.trim());
    if (url.protocol !== 'securepay:' || url.hostname !== 'pay') return null;
    const pa = (url.searchParams.get('pa') || '').toLowerCase();
    const account = (url.searchParams.get('to') || '').toUpperCase();
    const to = /^[a-z0-9.]{3,30}@securepay$/.test(pa) ? pa : /^SP\d{10}$/.test(account) ? account : null;
    if (!to) return null;
    const amount = url.searchParams.get('amount') || '';
    return {
      to,
      name: (url.searchParams.get('name') || '').slice(0, 80),
      amount: /^\d{1,9}(\.\d{1,2})?$/.test(amount) ? amount : '',
      note: (url.searchParams.get('note') || '').slice(0, 120),
    };
  } catch {
    return null;
  }
}

function Receive() {
  const { user } = useAuth();
  const { toast } = useFeedback();
  const [accounts, setAccounts] = useState(null);
  const [form, setForm] = useState({ accountNumber: '', amount: '', note: '' });
  const [svg, setSvg] = useState('');

  useEffect(() => {
    api('/accounts').then((a) => {
      setAccounts(a);
      if (a[0]) setForm((f) => ({ ...f, accountNumber: a[0].accountNumber }));
    }).catch((err) => toast(err, 'error'));
  }, [toast]);

  // Use the Pay ID for the primary account (shorter, nicer QR); a specific account number otherwise.
  const usePayId = user.payId && form.accountNumber === accounts?.[0]?.accountNumber;
  const payload = form.accountNumber
    ? `securepay://pay?${new URLSearchParams({ ...(usePayId ? { pa: user.payId } : { to: form.accountNumber }), name: user.fullName,
        ...(form.amount ? { amount: Number(form.amount).toFixed(2) } : {}), ...(form.note ? { note: form.note } : {}) })}`
    : '';

  useEffect(() => {
    if (!payload) return;
    QRCode.toString(payload, { type: 'svg', margin: 1, errorCorrectionLevel: 'M', color: { dark: '#0f172a', light: '#ffffff' } })
      .then(setSvg).catch(() => setSvg(''));
  }, [payload]);

  if (!accounts) return <Loading />;
  return (
    <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
      <Card title="Request money">
        <div className="space-y-4">
          <Field label="Into account">
            <Select value={form.accountNumber} onChange={(e) => setForm({ ...form, accountNumber: e.target.value })}>
              {accounts.map((a) => <option key={a.id} value={a.accountNumber}>{a.accountNumber} · {a.type.toLowerCase()}</option>)}
            </Select>
          </Field>
          <Field label="Amount (optional)" hint="Leave empty to let the payer choose.">
            <Input type="number" min="0.01" step="0.01" value={form.amount} onChange={(e) => setForm({ ...form, amount: e.target.value })} />
          </Field>
          <Field label="Note (optional)"><Input maxLength={120} value={form.note} onChange={(e) => setForm({ ...form, note: e.target.value })} /></Field>
        </div>
      </Card>
      <Card title="Your QR code" subtitle="Anyone with SecurePay can scan this to pay you.">
        <div className="flex flex-col items-center">
          {svg ? (
            <div className="w-56 rounded-2xl bg-white p-3 shadow-inner ring-1 ring-slate-200" dangerouslySetInnerHTML={{ __html: svg }} aria-label="Payment QR code" role="img" />
          ) : <Loading rows={2} />}
          <p className="mt-3 text-center text-sm font-medium text-slate-900">{user.fullName}</p>
          <p className="tabular text-xs text-slate-500">{form.accountNumber}{form.amount ? ` · ${money(form.amount)}` : ''}</p>
          <Button variant="secondary" icon="copy" className="mt-4" onClick={() => navigator.clipboard?.writeText(payload).then(() => toast('Payment link copied'), () => {})}>
            Copy payment link
          </Button>
        </div>
      </Card>
    </div>
  );
}

function Scan() {
  const navigate = useNavigate();
  const videoRef = useRef(null);
  const streamRef = useRef(null);
  const [scanning, setScanning] = useState(false);
  const [text, setText] = useState('');
  const [error, setError] = useState(null);
  const supported = typeof window !== 'undefined' && 'BarcodeDetector' in window;

  const stop = () => {
    streamRef.current?.getTracks().forEach((tr) => tr.stop());
    streamRef.current = null;
    setScanning(false);
  };
  useEffect(() => stop, []);

  const go = (raw) => {
    const p = parsePayload(raw);
    if (!p) {
      setError('That is not a SecurePay payment code.');
      return;
    }
    stop();
    const q = new URLSearchParams({ to: p.to, ...(p.amount ? { amount: p.amount } : {}), ...(p.note ? { note: p.note } : {}) });
    navigate(`/app/pay?${q}`);
  };

  const start = async () => {
    setError(null);
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } });
      streamRef.current = stream;
      setScanning(true);
      const video = videoRef.current;
      video.srcObject = stream;
      await video.play();
      const detector = new window.BarcodeDetector({ formats: ['qr_code'] });
      const loop = async () => {
        if (!streamRef.current) return;
        try {
          const codes = await detector.detect(video);
          if (codes.length) {
            go(codes[0].rawValue);
            return;
          }
        } catch {
          /* frame not ready yet */
        }
        requestAnimationFrame(loop);
      };
      loop();
    } catch {
      stop();
      setError('Camera not available. Allow camera access, or paste the payment link below.');
    }
  };

  return (
    <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
      <Card title="Scan a QR code">
        <div className="relative flex aspect-square max-h-80 w-full items-center justify-center overflow-hidden rounded-2xl bg-slate-900">
          <video ref={videoRef} className={`h-full w-full object-cover ${scanning ? '' : 'hidden'}`} muted playsInline />
          {!scanning && <Icon name="camera" className="h-12 w-12 text-slate-500" />}
          {scanning && <div className="pointer-events-none absolute inset-10 rounded-2xl border-2 border-cyan-300/80" />}
        </div>
        <div className="mt-4 flex gap-2">
          {!scanning ? (
            <Button icon="camera" onClick={start} disabled={!supported}>Start camera</Button>
          ) : <Button variant="secondary" onClick={stop}>Stop</Button>}
        </div>
        {!supported && <p className="mt-2 text-xs text-slate-500">This browser cannot read QR codes from the camera. Use Chrome or Edge, or paste the link.</p>}
      </Card>
      <Card title="Or paste a payment link">
        <form onSubmit={(e) => { e.preventDefault(); go(text); }} className="space-y-4">
          <ErrorBanner error={error} />
          <Field label="Payment link" hint="Looks like securepay://pay?to=SP...">
            <Input value={text} onChange={(e) => setText(e.target.value)} placeholder="securepay://pay?to=SP0123456789" />
          </Field>
          <Button type="submit" disabled={!text.trim()}>Continue</Button>
          <Notice tone="info">You will always see and confirm the recipient and amount before anything is paid.</Notice>
        </form>
      </Card>
    </div>
  );
}

export default function QrPay() {
  const t = useT();
  const [params] = useSearchParams();
  const [tab, setTab] = useState(params.get('tab') === 'receive' ? 'receive' : 'scan');
  return (
    <>
      <PageHeader icon="qr" title={t('nav.qr')} subtitle="Pay by scanning a code, or show yours to get paid."
                  action={<Tabs value={tab} onChange={setTab} tabs={[{ value: 'scan', label: 'Scan & pay', icon: 'camera' }, { value: 'receive', label: 'Receive', icon: 'qr' }]} />} />
      {tab === 'scan' ? <Scan /> : <Receive />}
    </>
  );
}
