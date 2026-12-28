import { useEffect, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { Mail, RotateCcw, Search, ShieldAlert, Upload, X } from 'lucide-react'
import { post, seconds, useLoad, when, type AppStatus, type CaseRow, type Stats, type UploadState } from '../api'
import { Dialog, ErrorNote, FraudBadge, RemindButton, StatusBadge, StatusIcon, WaitingFor } from '../ui'

const FILTERS = [
  ['', '', 'All'], ['PENDING', 'REVIEWER', 'Needs a person'], ['PENDING', 'VENDOR', 'Waiting for vendor'],
  ['APPROVED', '', 'Approved'], ['REJECTED', '', 'Rejected'],
] as const
const PAGE = 25

export default function Dashboard() {
  const [params, setParams] = useSearchParams()
  const go = useNavigate()
  const status = params.get('status') ?? '', owner = params.get('owner') ?? '', fraud = params.get('fraud') ?? '', batch = params.get('batch') ?? ''
  const page = Math.min(1e6, Math.max(0, Math.floor(Number(params.get('page')) || 0)))
  const [typed, setTyped] = useState(params.get('q') ?? '')
  const [resetting, setResetting] = useState(false)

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
  const list = useLoad<{ total: number; rows: CaseRow[] }>(`/api/cases?${query}`,
    (d) => (d.rows.some((r) => r.status === 'PROCESSING') || (stats.data?.processing ?? 0) > 0 || (stats.data?.sorting.files ?? 0) > 0 ? 1500 : 5000))
  // A link to a page that no longer exists, for example after the demo data was reset.
  const last = list.data ? Math.max(0, Math.ceil(list.data.total / PAGE) - 1) : page
  useEffect(() => {
    if (page > last) change({ page: last > 0 ? String(last) : '' })
  }, [page, last])
  const s = stats.data
  const share = s && s.total - s.processing > 0 ? Math.round((100 * s.handledAutomatically) / (s.total - s.processing)) : null

  return (
    <>
      <header className="page">
        <div><h1>Dashboard</h1><p>Every vendor submission, what was decided and why.</p></div>
        <div className="row">
          <button onClick={() => setResetting(true)}><RotateCcw size={16} aria-hidden />Reset demo data</button>
          <Link className="button primary" to="/new"><Upload size={16} aria-hidden />New submission</Link>
        </div>
      </header>
      <ErrorNote>{stats.error ?? list.error}</ErrorNote>

      {s && (
        <section className="overview" aria-label="Overview">
          <div className="hero">
            <span>Handled without a person</span>
            <strong>{share === null ? '-' : `${share}%`}</strong>
            <span>{share === null ? 'No finished cases yet' : `${s.handledAutomatically} of ${s.total - s.processing} cases`}
              {s.medianSeconds !== null && `. Typical time: ${seconds(s.medianSeconds)}`}</span>
          </div>
          <dl className="tiles">
            <div><dt><StatusIcon status="PENDING" owner="REVIEWER" />Needs a person</dt><dd>{s.waitingReviewer}</dd></div>
            <div><dt><StatusIcon status="PENDING" owner="VENDOR" />Waiting for vendor</dt><dd>{s.waitingVendor}</dd></div>
            <div><dt><StatusIcon status="APPROVED" />Approved</dt><dd>{s.approved}</dd></div>
            <div><dt><StatusIcon status="REJECTED" />Rejected</dt><dd>{s.rejected}</dd></div>
          </dl>
          <div className="reasons">
            <h2>Why cases were held up</h2>
            {s.reasons.length === 0 ? <p className="soft">Reasons appear here after the first problem.</p> : (
              <ol>{s.reasons.map((r) => (
                <li key={r.title} title={`${r.title}: ${r.count}`}>
                  <span>{r.title}</span>
                  <i style={{ width: `${(100 * r.count) / s.reasons[0].count}%` }} aria-hidden />
                  <b>{r.count}</b>
                </li>))}
              </ol>)}
          </div>
        </section>
      )}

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

      <section className="card">
        <div className="toolbar">
          <div className="segments" role="group" aria-label="Filter by status">
            {FILTERS.map(([st, ow, label]) => (
              <button key={label} aria-pressed={!fraud && st === status && ow === owner} onClick={() => change({ status: st, owner: ow, fraud: '' })}>{label}</button>
            ))}
            <button className="listed" aria-pressed={!!fraud} onClick={() => change({ status: '', owner: '', fraud: 'any' })}><ShieldAlert size={15} aria-hidden />Fraud list{s && s.fraud > 0 && ` (${s.fraud})`}</button>
          </div>
          {fraud && fraud !== 'any' && <button className="chip" onClick={() => change({ fraud: 'any' })}>Only {fraud}<X size={14} aria-label="Remove filter" /></button>}
          {batch && <><button className="chip" onClick={() => change({ batch: '' })}>One upload<X size={14} aria-label="Remove filter" /></button>
            <Link className="button" to={`/mailboxes?batch=${batch}`}><Mail size={16} aria-hidden />Emails to these vendors</Link></>}
          <label className="search"><Search size={16} aria-hidden />
            <input value={typed} onChange={(e) => setTyped(e.target.value)} placeholder="Vendor name or case number" aria-label="Search cases" /></label>
        </div>
        {list.data && list.data.rows.length === 0 ? (
          <div className="empty">
            {u && u.status !== 'DONE' ? <><h2>The files are being read</h2><p>The cases appear here as soon as it is clear which files belong to which vendor.</p></>
              : s?.total === 0 ? <><h2>No submissions yet</h2><p>Upload a vendor's documents, or run one of the ready-made samples.</p>
              <Link className="button primary" to="/new">Start with a sample</Link></>
              : fraud && !batch && !params.get('q') ? <><h2>No submission is like {fraud === 'any' ? 'a vendor' : fraud} on the fraud list</h2><p>Every submission is compared with the <Link to="/fraud-list">fraud list</Link>, detail by detail.</p></>
              : <><h2>Nothing matches</h2><p>Try another filter or search word.</p></>}
          </div>
        ) : (
          <div className="scroll"><table>
            <thead><tr><th>Case</th><th>Vendor</th><th>Status</th><th>Main reason</th><th>Decided by</th><th>Received</th></tr></thead>
            <tbody>{list.data?.rows.map((r) => (
              <tr key={r.id} className={`link ${r.fraud && r.fraud !== 'CLEARED' ? 'flagged' : ''}`} onClick={() => go(`/cases/${r.id}`)}>
                <td className="nowrap"><Link to={`/cases/${r.id}`} onClick={(e) => e.stopPropagation()}>{r.ref}</Link></td>
                <td>{r.vendorName ?? <span className="soft">{r.fileName}</span>}</td>
                <td><StatusBadge status={r.status} owner={r.owner} />
                  {r.fraud && <div className="under"><FraudBadge c={r} /></div>}
                  {r.waitingSince && <div className="held"><WaitingFor c={r} /><RemindButton id={r.id} remindedAt={r.remindedAt} onSent={list.reload} /></div>}</td>
                <td className="reason">{r.summary}</td>
                <td>{r.decidedBy}</td>
                <td className="nowrap">{when(r.createdAt)}</td>
              </tr>))}
            </tbody>
          </table></div>
        )}
        {list.data && list.data.total > PAGE && (
          <footer className="pager">
            <span>{page * PAGE + 1} to {Math.min(list.data.total, (page + 1) * PAGE)} of {list.data.total}</span>
            <button disabled={page === 0} onClick={() => change({ page: page > 1 ? String(page - 1) : '' })}>Previous</button>
            <button disabled={(page + 1) * PAGE >= list.data.total} onClick={() => change({ page: String(page + 1) })}>Next</button>
          </footer>
        )}
      </section>
      {resetting && <ResetDialog onClose={() => setResetting(false)} onDone={() => { setResetting(false); setParams({}); stats.reload(); list.reload() }} />}
    </>
  )
}

function ResetDialog({ onClose, onDone }: { onClose: () => void; onDone: () => void }) {
  const { data } = useLoad<AppStatus>('/api/status')
  const [pin, setPin] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  return (
    <Dialog title="Reset demo data?" onClose={onClose}>
      <p>This deletes every case, email and audit entry, and puts all made-up vendors, original details and the fraud list back as they were. Records you added or changed in the database yourself are lost. It cannot be undone.</p>
      {data?.resetNeedsPin && <label>PIN<input type="password" value={pin} onChange={(e) => setPin(e.target.value)} autoComplete="off" /></label>}
      <ErrorNote>{error}</ErrorNote>
      <button className="danger" disabled={busy} onClick={async () => {
        setBusy(true)
        try { await post('/api/admin/reset', { pin }); onDone() } catch (e) { setError((e as Error).message); setBusy(false) }
      }}>Delete all cases and reset</button>
    </Dialog>
  )
}
