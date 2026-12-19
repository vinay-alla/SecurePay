import { useCallback, useEffect, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import Icon from '../../components/icons.jsx';
import { Button, Card, Empty, ErrorBanner, Field, Input, Loading, Modal, PageHeader, Select, StatusBadge, Tabs, Textarea } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useLive } from '../../context/Live.jsx';
import { useT } from '../../context/Preferences.jsx';
import { api, dateTime, money } from '../../services/api.js';

const CATEGORIES = [
  ['GENERAL', 'General question'], ['UNAUTHORIZED_TRANSACTION', 'Unauthorised transaction'], ['DISPUTE', 'Dispute a payment'],
  ['FREEZE_REQUEST', 'Freeze my account'], ['CARD', 'Card problem'], ['ACCOUNT', 'Account problem'],
];

function Assistant() {
  const [messages, setMessages] = useState([
    { from: 'bot', text: 'Hi! I can explain risk scores, codes, held or declined payments, limits, cards and more, or check your balance. What can I help with?',
      suggestions: ['Why was my payment declined?', 'What is my balance?', 'How do I freeze my account?'] },
  ]);
  const [text, setText] = useState('');
  const [busy, setBusy] = useState(false);
  const end = useRef(null);

  useEffect(() => { end.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' }); }, [messages]);

  const ask = async (question) => {
    const q = question.trim();
    if (!q || busy) return;
    setMessages((m) => [...m, { from: 'me', text: q }]);
    setText('');
    setBusy(true);
    try {
      const a = await api('/support/assistant', { method: 'POST', body: { question: q } });
      setMessages((m) => [...m, { from: 'bot', text: a.answer, suggestions: a.suggestions, ticket: a.suggestTicket }]);
    } catch (err) {
      setMessages((m) => [...m, { from: 'bot', text: err.message }]);
    } finally {
      setBusy(false);
    }
  };

  const last = messages[messages.length - 1];
  return (
    <Card title="SecurePay assistant" subtitle="Explains things and looks up your own data. It can never move money or change settings.">
      <div className="h-80 space-y-3 overflow-y-auto rounded-xl bg-slate-50 p-3" aria-live="polite">
        {messages.map((m, i) => (
          <div key={i} className={`flex ${m.from === 'me' ? 'justify-end' : 'justify-start'}`}>
            <div className={`max-w-[85%] rounded-2xl px-3 py-2 text-sm ${m.from === 'me' ? 'rounded-br-sm bg-primary text-primary-fg' : 'rounded-bl-sm border border-slate-200 bg-surface text-slate-800'}`}>
              {m.text}
              {m.ticket && <p className="mt-1 text-xs text-slate-500">Need a person? Open the Tickets tab.</p>}
            </div>
          </div>
        ))}
        {busy && <p className="text-xs text-slate-400">Assistant is typing…</p>}
        <div ref={end} />
      </div>
      {last?.suggestions?.length > 0 && (
        <div className="mt-3 flex flex-wrap gap-2">
          {last.suggestions.map((s) => (
            <button key={s} onClick={() => ask(s)} className="rounded-full border border-slate-200 bg-surface px-3 py-1 text-xs text-slate-700 hover:bg-slate-50">{s}</button>
          ))}
        </div>
      )}
      <form onSubmit={(e) => { e.preventDefault(); ask(text); }} className="mt-3 flex gap-2">
        <Input value={text} onChange={(e) => setText(e.target.value)} maxLength={500} placeholder="Ask a question…" aria-label="Question" />
        <Button type="submit" icon="send" disabled={!text.trim() || busy}>Ask</Button>
      </form>
    </Card>
  );
}

function TicketThread({ ticketId, onBack }) {
  const { toast } = useFeedback();
  const [detail, setDetail] = useState(null);
  const [reply, setReply] = useState('');
  const load = useCallback((quiet) => api(`/support/tickets/${ticketId}`).then(setDetail).catch((e) => { if (!quiet) toast(e, 'error'); }), [ticketId, toast]);
  useEffect(() => { load(); }, [load]);
  useLive(['tickets'], load);

  const send = async (e) => {
    e.preventDefault();
    try {
      setDetail(await api(`/support/tickets/${ticketId}/messages`, { method: 'POST', body: { body: reply } }));
      setReply('');
    } catch (err) {
      toast(err, 'error');
    }
  };
  const close = async () => {
    setDetail(await api(`/support/tickets/${ticketId}/close`, { method: 'POST' }));
    toast('Ticket closed');
  };

  if (!detail) return <Loading />;
  const tk = detail.ticket;
  return (
    <Card title={tk.subject} subtitle={`${tk.ticketNumber} · ${tk.category.replaceAll('_', ' ').toLowerCase()}${tk.caseNumber ? ` · fraud case ${tk.caseNumber}` : ''}`}
          action={<div className="flex items-center gap-2"><StatusBadge status={tk.status} /><Button variant="secondary" onClick={onBack}>Back</Button></div>}>
      <ol className="space-y-3">
        {detail.messages.map((m) => (
          <li key={m.id} className={`rounded-xl p-3 text-sm ${m.authorType === 'CUSTOMER' ? 'ml-8 bg-brand-50' : m.authorType === 'SYSTEM' ? 'bg-slate-50' : 'mr-8 border border-slate-200 bg-surface'}`}>
            <p className="mb-1 text-xs font-medium text-slate-500">{m.authorName} · {dateTime(m.createdAt)}</p>
            <p className="whitespace-pre-wrap text-slate-800">{m.body}</p>
          </li>
        ))}
      </ol>
      {tk.status !== 'CLOSED' && (
        <form onSubmit={send} className="mt-4 space-y-2">
          <Textarea required maxLength={4000} value={reply} onChange={(e) => setReply(e.target.value)} placeholder="Write a reply…" aria-label="Reply" />
          <div className="flex gap-2">
            <Button type="submit" disabled={!reply.trim()}>Send</Button>
            <Button type="button" variant="ghost" onClick={close}>Close ticket</Button>
          </div>
        </form>
      )}
    </Card>
  );
}

export function NewTicketDialog({ onClose, onCreated, presetTransaction, presetCategory }) {
  const [form, setForm] = useState({ category: presetCategory || 'GENERAL', subject: '', message: '', transactionId: presetTransaction?.id || '' });
  const [txns, setTxns] = useState([]);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const needsTxn = form.category === 'DISPUTE' || form.category === 'UNAUTHORIZED_TRANSACTION';

  useEffect(() => { api('/transactions?size=30').then((r) => setTxns(r.items)).catch(() => {}); }, []);

  const submit = async (e) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = await api('/support/tickets', { method: 'POST', body: { ...form, transactionId: form.transactionId ? Number(form.transactionId) : null } });
      onCreated(res);
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal title="Contact support" onClose={onClose} wide>
      <form onSubmit={submit} className="space-y-4">
        <ErrorBanner error={error} />
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <Field label="Topic">
            <Select value={form.category} onChange={(e) => setForm({ ...form, category: e.target.value })}>
              {CATEGORIES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
            </Select>
          </Field>
          <Field label={`Transaction${needsTxn ? '' : ' (optional)'}`}>
            <Select value={form.transactionId} required={needsTxn} onChange={(e) => setForm({ ...form, transactionId: e.target.value })}>
              <option value="">None</option>
              {presetTransaction && !txns.some((x) => x.id === presetTransaction.id) && <option value={presetTransaction.id}>{presetTransaction.reference}</option>}
              {txns.map((x) => <option key={x.id} value={x.id}>{new Date(x.createdAt).toLocaleDateString('en-IN')} · {money(x.amount)} · {x.description.slice(0, 30)}</option>)}
            </Select>
          </Field>
        </div>
        <Field label="Subject"><Input required maxLength={160} value={form.subject} onChange={(e) => setForm({ ...form, subject: e.target.value })} /></Field>
        <Field label="What happened?"><Textarea required maxLength={4000} value={form.message} onChange={(e) => setForm({ ...form, message: e.target.value })} /></Field>
        {form.category === 'UNAUTHORIZED_TRANSACTION' && (
          <p className="rounded-lg bg-rose-50 p-3 text-sm text-rose-800">Freeze your account first from Accounts &gt; Emergency freeze to stop any further payments. We will open a fraud case automatically.</p>
        )}
        <Button type="submit" busy={busy}>Submit</Button>
      </form>
    </Modal>
  );
}

export default function Support() {
  const t = useT();
  const { toast } = useFeedback();
  const [params] = useSearchParams();
  const [tab, setTab] = useState(params.get('tab') || 'help');
  const [faq, setFaq] = useState([]);
  const [tickets, setTickets] = useState(null);
  const [open, setOpen] = useState(null);
  const [creating, setCreating] = useState(false);
  const [expanded, setExpanded] = useState(null);

  const load = useCallback((quiet) => api('/support/tickets').then(setTickets).catch(() => { if (!quiet) setTickets([]); }), []);
  useLive(['tickets'], load);
  useEffect(() => {
    api('/support/faq').then(setFaq).catch(() => {});
    load();
  }, [load]);

  return (
    <>
      <PageHeader icon="help" title={t('nav.support')} subtitle="Answers in seconds, or talk to our team."
                  action={<div className="flex flex-wrap gap-2">
                    <Tabs value={tab} onChange={setTab} tabs={[{ value: 'help', label: 'Help', icon: 'sparkles' },
                      { value: 'tickets', label: 'My tickets', icon: 'chat', count: (tickets || []).filter((x) => x.status === 'OPEN' || x.status === 'IN_PROGRESS').length }]} />
                    <Button icon="plus" onClick={() => setCreating(true)}>New ticket</Button>
                  </div>} />
      {tab === 'help' ? (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
          <Assistant />
          <Card title="Frequently asked questions">
            <ul className="divide-y divide-slate-100">
              {faq.map((f) => (
                <li key={f.id}>
                  <button className="flex w-full items-center justify-between gap-2 py-3 text-left text-sm font-medium text-slate-800"
                          aria-expanded={expanded === f.id} onClick={() => setExpanded(expanded === f.id ? null : f.id)}>
                    {f.question}
                    <Icon name="chevronRight" className={`h-4 w-4 shrink-0 text-slate-400 transition-transform ${expanded === f.id ? 'rotate-90' : ''}`} />
                  </button>
                  {expanded === f.id && <p className="pb-3 text-sm text-slate-600 animate-in">{f.answer}</p>}
                </li>
              ))}
            </ul>
          </Card>
        </div>
      ) : open ? (
        <TicketThread ticketId={open} onBack={() => { setOpen(null); load(); }} />
      ) : (
        <Card>
          {!tickets ? <Loading /> : tickets.length === 0 ? <Empty icon="chat" title="No tickets">Use New ticket to reach our team.</Empty> : (
            <ul className="divide-y divide-slate-100">
              {tickets.map((tk) => (
                <li key={tk.id}>
                  <button onClick={() => setOpen(tk.id)} className="-mx-2 flex w-full items-center gap-3 rounded-lg px-2 py-3 text-left hover:bg-slate-50">
                    <div className="min-w-0 flex-1">
                      <p className="truncate font-medium text-slate-900">{tk.subject}</p>
                      <p className="text-xs text-slate-500">{tk.ticketNumber} · updated {dateTime(tk.updatedAt)}{tk.caseNumber && ` · ${tk.caseNumber}`}</p>
                    </div>
                    <StatusBadge status={tk.status} />
                  </button>
                </li>
              ))}
            </ul>
          )}
        </Card>
      )}
      {creating && <NewTicketDialog onClose={() => setCreating(false)}
                                    onCreated={(res) => { setCreating(false); toast(`Ticket ${res.ticket.ticketNumber} created`); setTab('tickets'); setOpen(res.ticket.id); load(); }} />}
    </>
  );
}
