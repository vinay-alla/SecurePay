import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, Card, Empty, ErrorBanner, Field, Loading, PageHeader, Select, StatusBadge, Tabs, Textarea } from '../../components/ui.jsx';
import { useFeedback } from '../../context/Feedback.jsx';
import { useLive } from '../../context/Live.jsx';
import { api, dateTime } from '../../services/api.js';

export default function SupportDesk() {
  const { toast } = useFeedback();
  const [openOnly, setOpenOnly] = useState(true);
  const [list, setList] = useState(null);
  const [selected, setSelected] = useState(null);
  const [reply, setReply] = useState('');
  const [status, setStatus] = useState('IN_PROGRESS');
  const [error, setError] = useState(null);

  const load = useCallback((quiet) => api(`/admin/tickets?openOnly=${openOnly}&size=50`).then((r) => setList(r.items)).catch(quiet ? () => {} : setError), [openOnly]);
  useEffect(() => { load(); }, [load]);
  // Also refresh the open conversation, unless the agent has switched to another ticket meanwhile.
  useLive(['tickets'], () => Promise.all([load(true), selected
    && api(`/admin/tickets/${selected.ticket.id}`).then((d) => setSelected((s) => (s?.ticket.id === d.ticket.id ? d : s))).catch(() => {})]));

  const open = async (id) => {
    setSelected(await api(`/admin/tickets/${id}`));
    setReply('');
  };

  const send = async (e) => {
    e.preventDefault();
    try {
      setSelected(await api(`/admin/tickets/${selected.ticket.id}/reply`, { method: 'POST', body: { body: reply || null, status } }));
      setReply('');
      toast('Reply sent');
      load();
    } catch (err) {
      toast(err, 'error');
    }
  };

  return (
    <>
      <PageHeader icon="chat" title="Support desk" subtitle="Customer tickets. Disputes are linked to fraud cases automatically."
                  action={<Tabs value={openOnly ? 'open' : 'all'} onChange={(v) => setOpenOnly(v === 'open')} tabs={[{ value: 'open', label: 'Open' }, { value: 'all', label: 'All' }]} />} />
      <ErrorBanner error={error} />
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-5">
        <Card className="lg:col-span-2" padded={false}>
          {!list ? <div className="p-5"><Loading /></div> : list.length === 0 ? <Empty icon="chat" title="No tickets" /> : (
            <ul className="divide-y divide-slate-100">
              {list.map((t) => (
                <li key={t.id}>
                  <button onClick={() => open(t.id)} className={`w-full px-5 py-3 text-left hover:bg-slate-50 ${selected?.ticket.id === t.id ? 'bg-brand-50' : ''}`}>
                    <div className="flex items-center justify-between gap-2">
                      <p className="truncate text-sm font-medium text-slate-900">{t.subject}</p>
                      <StatusBadge status={t.status} />
                    </div>
                    <p className="text-xs text-slate-500">{t.customerName} · {t.category.replaceAll('_', ' ').toLowerCase()} · {dateTime(t.updatedAt)}</p>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </Card>
        <div className="lg:col-span-3">
          {!selected ? <Card><Empty icon="chat">Select a ticket to read and reply.</Empty></Card> : (
            <Card title={selected.ticket.subject}
                  subtitle={`${selected.ticket.ticketNumber} · ${selected.ticket.customerName} (${selected.ticket.customerEmail})`}
                  action={<StatusBadge status={selected.ticket.status} />}>
              {(selected.ticket.caseNumber || selected.ticket.transactionReference) && (
                <p className="mb-3 text-sm text-slate-600">
                  {selected.ticket.transactionReference && <>Transaction <span className="tabular">{selected.ticket.transactionReference}</span>. </>}
                  {selected.ticket.caseNumber && <>Linked to fraud case <Link to="/admin/cases" className="tabular text-brand-700">{selected.ticket.caseNumber}</Link>.</>}
                </p>
              )}
              <ol className="max-h-96 space-y-3 overflow-y-auto">
                {selected.messages.map((m) => (
                  <li key={m.id} className={`rounded-xl p-3 text-sm ${m.authorType === 'AGENT' ? 'ml-8 bg-brand-50' : m.authorType === 'SYSTEM' ? 'bg-slate-50' : 'mr-8 border border-slate-200'}`}>
                    <p className="mb-1 text-xs font-medium text-slate-500">{m.authorName} · {dateTime(m.createdAt)}</p>
                    <p className="whitespace-pre-wrap text-slate-800">{m.body}</p>
                  </li>
                ))}
              </ol>
              <form onSubmit={send} className="mt-4 space-y-3">
                <Textarea value={reply} onChange={(e) => setReply(e.target.value)} maxLength={4000} placeholder="Reply to the customer…" aria-label="Reply" />
                <div className="flex flex-wrap items-end gap-2">
                  <div className="w-44"><Field label="Set status">
                    <Select value={status} onChange={(e) => setStatus(e.target.value)}>
                      <option value="IN_PROGRESS">In progress</option><option value="RESOLVED">Resolved</option><option value="CLOSED">Closed</option>
                    </Select>
                  </Field></div>
                  <Button type="submit" icon="send">{reply.trim() ? 'Send reply' : 'Update status'}</Button>
                </div>
              </form>
            </Card>
          )}
        </div>
      </div>
    </>
  );
}
