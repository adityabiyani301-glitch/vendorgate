import { useEffect, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { Mail, Search, ShieldAlert, ShieldCheck, Upload, X } from 'lucide-react'
import { seconds, useLoad, when, type CaseRow, type Stats, type UploadState } from '../api'
import { ErrorNote, RemindButton, StatusBadge, Wait, WaitingFor } from '../ui'

/** Word, status, owner, "any" for the ones like the fraud list, and how many there are. */
const TABS: [string, string, string, string, (s: Stats) => number][] = [
  ['All', '', '', '', (s) => s.total],
  ['Needs a person', 'PENDING', 'REVIEWER', '', (s) => s.waitingReviewer],
  ['Waiting for vendor', 'PENDING', 'VENDOR', '', (s) => s.waitingVendor],
  ['Approved', 'APPROVED', '', '', (s) => s.approved],
  ['Rejected', 'REJECTED', '', '', (s) => s.rejected],
  ['Fraud matches', '', '', 'any', (s) => s.fraud],
]
const PAGE = 25

/** True on a screen where the reasons fit beside the table. */
function useWide() {
  const [query] = useState(() => matchMedia('(min-width: 1277px)'))
  const [wide, setWide] = useState(query.matches)
  useEffect(() => {
    const change = () => setWide(query.matches)
    query.addEventListener('change', change)
    return () => query.removeEventListener('change', change)
  }, [query])
  return wide
}

export default function Dashboard() {
  const [params, setParams] = useSearchParams()
  const go = useNavigate()
  const wide = useWide()
  const status = params.get('status') ?? '', owner = params.get('owner') ?? '', fraud = params.get('fraud') ?? '', batch = params.get('batch') ?? '', reason = params.get('reason') ?? ''
  const page = Math.min(1e6, Math.max(0, Math.floor(Number(params.get('page')) || 0)))
  const [typed, setTyped] = useState(params.get('q') ?? '')

  const change = (next: Record<string, string>) => {
    const p = new URLSearchParams(params)
    p.delete('page')
    Object.entries(next).forEach(([k, v]) => (v ? p.set(k, v) : p.delete(k)))
    setParams(p, { replace: true })
  }
  useEffect(() => {
    if (typed === (params.get('q') ?? '')) return
    const t = setTimeout(() => change({ q: typed }), 300)
    return () => clearTimeout(t)
  })

  const stats = useLoad<Stats>('/api/stats', (s) => (s.processing > 0 || s.sorting.files > 0 ? 1500 : 5000))
  const upload = useLoad<UploadState>(batch ? `/api/uploads/${batch}` : null, (u) => (u.status === 'DONE' || u.status === 'FAILED' ? 5000 : 800))
  const u = batch ? upload.data : null
  const query = new URLSearchParams({ status, owner, q: params.get('q') ?? '', page: String(page), size: String(PAGE) })
  if (batch) query.set('batch', batch)
  if (fraud) query.set('fraud', fraud)
  if (reason) query.set('reason', reason)
  const list = useLoad<{ total: number; rows: CaseRow[] }>(`/api/cases?${query}`,
    (d) => (d.rows.some((r) => r.status === 'PROCESSING') || (stats.data?.processing ?? 0) > 0 || (stats.data?.sorting.files ?? 0) > 0 ? 1500 : 5000))
  // A link to a page that no longer exists, for example after the demo data was reset.
  const last = list.data ? Math.max(0, Math.ceil(list.data.total / PAGE) - 1) : page
  useEffect(() => {
    if (page > last) change({ page: last > 0 ? String(last) : '' })
  }, [page, last])
  const s = stats.data
  const finished = s ? s.total - s.processing : 0
  const parts = s ? ([['person', s.waitingReviewer], ['vendor', s.waitingVendor], ['ok', s.approved], ['bad', s.rejected]] as const).filter(([, n]) => n > 0) : []
  // One question at a time: a reason is looked for in all cases, and a tab starts without a reason.
  const tab = (st: string, ow: string, fr: string) => change({ status: st, owner: ow, fraud: fr, reason: '' })
  const choose = (title: string) => change({ status: '', owner: '', fraud: '', reason: reason === title ? '' : title })

  const why = s && (
    <>
      <p className="soft small">{s.reasons.length === 0 ? 'Reasons appear here after the first problem.' : 'Click a reason to see its cases'}</p>
      {s.reasons.map((r) => (
        <button key={r.title} aria-pressed={reason === r.title} onClick={() => choose(r.title)}>
          <span>{r.title}<b>{r.count}</b></span><i style={{ width: `${(100 * r.count) / s.reasons[0].count}%` }} aria-hidden /></button>))}
    </>)

  const head = (
    <header className="page"><h1>Dashboard</h1>
      <Link className="button primary" to="/new"><Upload size={18} aria-hidden />New submission</Link></header>)
  // The numbers stand above the cases. If they came in later, they would push them away right under the mouse.
  if (!s && !stats.error && !stats.late) return <>{head}<Wait>Loading the cases</Wait></>

  return (
    <>
      {head}
      <ErrorNote>{stats.error ?? list.error}</ErrorNote>

      {s && (
        <>
          <p className="soft"><b className="strong">{s.total} case{s.total === 1 ? '' : 's'}.</b> {finished > 0 && `${s.handledAutomatically} ${s.handledAutomatically === 1 ? 'was' : 'were'} handled without a person (${Math.round((100 * s.handledAutomatically) / finished)}%).`}
            {finished > 0 && s.medianSeconds !== null && ` A typical check took ${seconds(s.medianSeconds)}.`}</p>
          <div className="band" aria-hidden>{parts.map(([cls, n]) => <i key={cls} className={cls} style={{ flexGrow: n }} />)}</div>
        </>)}

      {u?.status === 'FAILED' && <ErrorNote>These files could not be sorted by vendor. Please upload them again.</ErrorNote>}
      {u?.status === 'DONE' && u.files > 1 && (
        <p className="notice"><b>{u.files} files from {u.vendors} vendor{u.vendors === 1 ? '' : 's'}.</b> Every vendor has a case of their own below, with its own checks and email.
          {list.data?.rows.some((r) => r.sample?.startsWith('TRY-')) && ' The pages were read from a saved result, and every check runs live.'}</p>)}
      {s && s.sorting.files > 0 && (
        <p className="working" role="status"><progress max={s.sorting.files} value={s.sorting.read} />
          Reading the files and sorting them by vendor: {s.sorting.read} of {s.sorting.files}</p>
      )}
      {s && s.processing > 0 && (
        <p className="working" role="status"><progress max={s.total} value={s.total - s.processing} />
          {s.processing} still being processed</p>
      )}

      <div className="tabs counts" role="group" aria-label="Which cases to show">
        {TABS.map(([label, st, ow, fr, count]) => (
          <button key={label} aria-pressed={!reason && st === status && ow === owner && fr === (fraud ? 'any' : '')} onClick={() => tab(st, ow, fr)}>{s && <b>{count(s)}</b>}{label}</button>))}
        <label className="search"><Search size={18} aria-hidden />
          <input value={typed} onChange={(e) => setTyped(e.target.value)} placeholder="Search vendor or case" aria-label="Search cases" /></label>
      </div>

      <div className="beside">
        <section>
          {(reason || batch || (fraud && fraud !== 'any')) && (
            <div className="toolbar">
              {reason && <button className="chip" onClick={() => change({ reason: '' })}>{reason}<X size={14} aria-label="Remove filter" /></button>}
              {fraud && fraud !== 'any' && <button className="chip" onClick={() => change({ fraud: 'any' })}>Only {fraud}<X size={14} aria-label="Remove filter" /></button>}
              {batch && <><button className="chip" onClick={() => change({ batch: '' })}>One upload<X size={14} aria-label="Remove filter" /></button>
                <Link className="button" to={`/mailboxes?batch=${batch}`}><Mail size={16} aria-hidden />Emails to these vendors</Link></>}
            </div>)}
          {list.data && list.data.rows.length === 0 ? (
            <div className="empty">
              {u && u.status !== 'DONE' ? <><h2>The files are being read</h2><p>The cases appear here as soon as it is clear which files belong to which vendor.</p></>
                : s?.total === 0 ? <><h2>No submissions yet</h2><p>Upload a vendor's documents, or run one of the ready-made samples.</p>
                <Link className="button primary" to="/new">Start with a sample</Link></>
                : fraud && !batch && !params.get('q') ? <><h2>No submission is like {fraud === 'any' ? 'a vendor' : fraud} on the fraud list</h2><p>Every submission is compared with the <Link to="/fraud-list">fraud list</Link>, detail by detail.</p></>
                : <><h2>Nothing matches</h2><p>Try another filter or search word.</p></>}
            </div>
          ) : (
            <div className="scroll"><table className="stack cases">
              <thead><tr><th>Vendor</th><th>Status</th><th>Main reason</th><th>Decided by</th></tr></thead>
              <tbody>{list.data?.rows.map((r) => (
                <tr key={r.id} className="link" onClick={() => go(`/cases/${r.id}`)}>
                  <td><Link className="plain" to={`/cases/${r.id}`} onClick={(e) => e.stopPropagation()}>{r.vendorName ?? r.fileName ?? r.ref}</Link><small className="block soft">{r.ref}<span className="got">, received {when(r.createdAt)}</span></small></td>
                  <td><StatusBadge status={r.status} owner={r.owner} />
                    {r.waitingSince && <div className="held"><WaitingFor c={r} /><RemindButton c={r} onSent={list.reload} /></div>}</td>
                  <td className="reason"><span className="brief">{r.summary}</span><Shares r={r} /><Fraud r={r} /></td>
                  <td className="by" data-label="Decided by"><Decided r={r} /></td>
                </tr>))}
              </tbody>
            </table></div>
          )}
          {!list.data && !list.error && <div className="empty"><Wait>Loading the cases</Wait></div>}
          {list.data && list.data.total > PAGE && (
            <footer className="pager">
              <span>{page * PAGE + 1} to {Math.min(list.data.total, (page + 1) * PAGE)} of {list.data.total}</span>
              <button disabled={page === 0} onClick={() => change({ page: page > 1 ? String(page - 1) : '' })}>Previous</button>
              <button disabled={(page + 1) * PAGE >= list.data.total} onClick={() => change({ page: String(page + 1) })}>Next</button>
            </footer>
          )}
        </section>
        {why && (wide ? <aside className="why"><h2>Why cases were held up</h2>{why}</aside>
          : <details className="why"><summary>Why cases were held up</summary>{why}</details>)}
      </div>
    </>
  )
}

/** The other vendor or case that this one shares something with, such as the bank account. The case page puts both next to each other. */
function Shares({ r }: { r: CaseRow }) {
  if (!r.like) return null
  const { shared, code, name, caseId } = r.like
  return (
    <small className="block shares">Same {shared} as <Link to={caseId ? `/cases/${caseId}` : `/vendors?q=${encodeURIComponent(code)}`} onClick={(e) => e.stopPropagation()}>{code}</Link>{name && `, ${name}`}</small>)
}

function Fraud({ r }: { r: CaseRow }) {
  if (!r.fraud) return null
  return r.fraud === 'CLEARED' ? <span className="fm cleared"><ShieldCheck size={14} aria-hidden />Compared with {r.fraudCode}: somebody else</span>
    : <span className="fm"><ShieldAlert size={14} aria-hidden />Fraud match {r.fraudCode}</span>
}

/** Nobody has decided a case that is still open. */
function Decided({ r }: { r: CaseRow }) {
  const waits = r.status === 'PENDING' && r.owner === 'VENDOR'
  const who = r.status === 'PROCESSING' ? 'Being checked' : waits ? 'Vendor asked' : r.status === 'PENDING' || r.status === 'FAILED' ? 'Not decided yet' : r.decidedBy ?? 'Rules'
  return <>{who}<small className="block soft">{when((waits && r.waitingSince) || r.updatedAt)}</small></>
}
