import { Fragment, useEffect, useState } from 'react'
import { AlertTriangle, ChevronDown, ChevronRight, Inbox as InboxIcon, Mail, MailCheck, Search, Send, X } from 'lucide-react'
import { Link, useSearchParams } from 'react-router-dom'
import { howLong, post, useLoad, when, type AppStatus, type InboxState, type MailMessage, type Mailboxes as Boxes } from '../api'
import { CopyNote, copyWord, EmailBody, ErrorNote, Subject, vendorMail, Wait } from '../ui'

const STEP = 50
const count = (n: number, one: string) => `${n} ${one}${n === 1 ? '' : 's'}`

/** Every email the app wrote: a log of all of them, and what each made-up vendor sees in their inbox. */
export default function Mailboxes() {
  const [params, setParams] = useSearchParams()
  const address = params.get('address')?.toLowerCase() ?? '', batch = params.get('batch') ?? '', q = params.get('q') ?? ''
  const [typed, setTyped] = useState(q)
  const query = new URLSearchParams()
  if (q) query.set('q', q)
  if (batch) query.set('batch', batch)
  const { data, error, reload } = useLoad<Boxes>(`/api/mailboxes?${query}`, () => 4000)
  const status = useLoad<AppStatus>('/api/status')
  // What is known about your inbox stands above the emails. If it came in later, it would push them away right under the mouse.
  const ready = data && (status.data || status.error || status.late)

  const change = (next: Record<string, string>) => {
    const p = new URLSearchParams(params)
    Object.entries(next).forEach(([k, v]) => (v ? p.set(k, v) : p.delete(k)))
    setParams(p, { replace: true })
  }
  useEffect(() => {
    if (typed === q) return
    const t = setTimeout(() => change({ q: typed }), 300)
    return () => clearTimeout(t)
  })
  if (address) query.set('address', address)
  const none = data?.total === 0 && !q && !batch

  return (
    <>
      <header className="page"><h1>Mailboxes</h1>
        {batch && <button className="chip" onClick={() => change({ batch: '' })}>One upload<X size={14} aria-label="Remove filter" /></button>}
        {!none && <label className="search"><Search size={18} aria-hidden />
          <input value={typed} onChange={(e) => setTyped(e.target.value)} placeholder="Vendor, case, address or subject" aria-label="Search emails" /></label>}</header>
      <p className="intro">Every email the app wrote, for single and bulk uploads. Vendors are made up, so their inboxes are here. Open a link in an email to act as the vendor.</p>
      <ErrorNote>{error}</ErrorNote>
      {ready ? <YourInbox s={data.inbox} status={status.data} onSend={reload} /> : !error && <div className="empty"><Wait>Loading the emails</Wait></div>}
      {none ? <div className="empty"><h2>No mail yet</h2><p>Run a sample, and the email to that vendor arrives here.</p><Link to="/new">New submission</Link></div> : ready && (
        <div className="mail">
          <section aria-label="Mailboxes"><ul className="boxes">
            <li><button aria-pressed={!address} onClick={() => change({ address: '' })}><b>All emails</b><span className="soft small">{count(data.total, 'email')}</span></button></li>
            {data.boxes.map((b) => (
              <li key={b.address}><button aria-pressed={b.address === address} onClick={() => change({ address: b.address })}>
                <b><Address a={b.address} /></b><span className="soft small">{count(b.count, 'email')}, latest {when(b.latestAt)}</span>
                <span className="small"><Subject text={b.latestSubject} /></span></button></li>))}</ul></section>
          <section>
            <h2>{address ? <Address a={address} /> : 'All emails'}</h2>
            {address === 'none' && <p className="soft">These vendors gave no valid address, so their email could not be delivered. Contact them another way.</p>}
            <Log key={query.toString()} query={query.toString()} single={!!address} />
          </section>
        </div>)}
    </>
  )
}

/** A long address breaks after the @. What comes then stays together, and breaks at its dots when it is still too long. */
function Address({ a }: { a: string }) {
  const [name, domain = ''] = a.split('@')
  return a === 'none' ? <>No email address</> : <>{name}@<wbr /><span className="domain">{domain.split(/(?=\.)/).map((part, i) => <Fragment key={i}>{i > 0 && <wbr />}{part}</Fragment>)}</span></>
}

/** How emails are sent, and what reached your own inbox. */
function YourInbox({ s, status, onSend }: { s: InboxState; status: AppStatus | null; onSend: () => void }) {
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const note = status && <p>{status.emailReady ? 'Every email goes to the synthetic mailboxes and a copy to your real inbox.' : 'Emails go to the synthetic mailboxes.'}
    {status.reminderMinutes > 0 && ` Reminder after ${howLong(status.reminderMinutes)} without an answer.`}</p>
  if (!s.address) return (
    <section className="inbox" aria-label="Your inbox"><Mail aria-hidden />
      <div className="grow">{note}<p>To get a copy of each one in your own inbox, set up the email service in the <span className="code">.env</span> file.</p></div></section>)
  const send = async () => {
    setBusy(true)
    setError(null)
    try { await post('/api/mailboxes/copies', {}); onSend() } catch (e) { setError((e as Error).message) }
    setBusy(false)
  }
  return (
    <section className="inbox" aria-label="Your inbox">
      {s.problem ? <AlertTriangle className="person" aria-hidden /> : <MailCheck className="ok" aria-hidden />}
      <div className="grow">
        <h2>Your inbox: {s.address}</h2>
        {note}
        <p>{count(s.sent, 'no-reply copy').replace('copys', 'copies')} sent, {s.sentToday} of them in the last 24 hours{s.waiting > 0 && `. ${s.waiting} waiting`}.</p>
        {s.problem && <p>The email service did not take the last one: {s.problem}. {s.nextTry && `Next try ${when(s.nextTry)}. `}Nothing is lost, the waiting ones follow by themselves.</p>}
        <ErrorNote>{error}</ErrorNote>
      </div>
      {s.missing > 0 && <button onClick={send} disabled={busy}><Send size={16} aria-hidden />Send me the {count(s.missing, 'earlier email')} I never got</button>}
    </section>
  )
}

function Log({ query, single }: { query: string; single: boolean }) {
  const [size, setSize] = useState(STEP)
  const [open, setOpen] = useState<string | null>(null)
  const { data, error } = useLoad<{ total: number; rows: MailMessage[] }>(`/api/mailboxes/messages?${query}&size=${size}`, () => 4000)
  // In one mailbox the newest email is open from the start.
  const shown = open ?? (single ? data?.rows[0]?.id : null)
  if (!data) return error ? <ErrorNote>{error}</ErrorNote> : <div className="empty"><Wait>Loading the emails</Wait></div>
  if (data.rows.length === 0) return <div className="empty"><InboxIcon aria-hidden /><h2>No email matches</h2><p>Try part of the vendor's name or the case number.</p></div>
  return (
    <>
      <div className="scroll"><table className="log stack">
        <thead><tr><th>Time</th><th>Email</th><th>Case</th><th>Vendor's mailbox</th><th>Your inbox</th></tr></thead>
        <tbody>{data.rows.map((m) => {
          const [cls, Icon, word] = vendorMail(m), [cls2, Icon2, word2] = copyWord(m)
          const isOpen = shown === m.id
          return (
            <Fragment key={m.id}>
              <tr className={`link ${isOpen ? 'open' : ''}`} onClick={() => setOpen(isOpen ? '' : m.id)}>
                <td className="nowrap">{when(m.createdAt)}</td>
                <td><button className="subject" aria-expanded={isOpen}>{isOpen ? <ChevronDown size={16} aria-hidden /> : <ChevronRight size={16} aria-hidden />}{m.subject.replace(` (${m.ref})`, '')}</button>
                  <small className="soft">To: {m.to ? <Address a={m.to} /> : 'no valid address'}</small></td>
                <td className="nowrap" data-label="Case"><Link to={`/cases/${m.caseId}`} onClick={(e) => e.stopPropagation()}>{m.ref}</Link><small className="soft block">{m.bulk ? 'Many vendors' : 'One vendor'}</small></td>
                <td data-label="Vendor's mailbox"><span className={`badge ${cls}`}><Icon aria-hidden />{word}</span></td>
                <td data-label="Your inbox"><span className={`badge ${cls2}`}><Icon2 aria-hidden />{word2}</span></td>
              </tr>
              {isOpen && <tr className="body"><td colSpan={5} className="email">
                <p className="soft small">{m.vendorName && `${m.vendorName}. `}From: {m.from}. To: {m.to ?? 'no valid address'}</p>
                <EmailBody text={m.body} /><CopyNote m={m} /></td></tr>}
            </Fragment>)
        })}</tbody>
      </table></div>
      {data.total > data.rows.length && <footer className="pager"><span>{data.rows.length} of {data.total}</span><button onClick={() => setSize(size + STEP)}>Show more</button></footer>}
    </>
  )
}
