import { useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import {
  AlertTriangle, Check, Circle, CircleCheck, CircleMinus, CircleX, Database, Download, Info, Loader, Pencil, RotateCw, ScanSearch, Split,
} from 'lucide-react'
import { call, duration, post, save, seconds, useLoad, when, type CaseDetail, type CompareRow, type Finding, type MarkPair, type Original, type Run, type Sheet, type Stage } from '../api'
import { CopyNote, DropZone, EmailBody, ErrorNote, FraudBadge, RemindButton, sendMore, StatusBadge, useReviewer, vendorMail, WaitingFor } from '../ui'
import { AllDetails, Counts } from './AllDetails'
import { FraudMatch, listed } from './FraudMatch'
import { Investigation } from './Investigation'
import { Lines, problems, Problems, Technical, type Place } from './Problems'
import { Shared } from './Shared'

const TABS = ['Checks', 'All details', 'Compare details', 'Emails', 'Audit trail'] as const
const SAVED = 'Read from saved result'
const jump = (to: HTMLElement | null) => to?.scrollIntoView({ block: 'start', behavior: 'smooth' })

export default function CasePage() {
  const { id } = useParams()
  const { data: c, error, reload } = useLoad<CaseDetail>(`/api/cases/${id}`, (d) => (d.status === 'PROCESSING' ? 500 : 4000))
  const [tab, setTab] = useState<(typeof TABS)[number]>('Checks')
  const [editing, setEditing] = useState(false)
  // One look per run. The number of the run is in the address, so a new run asks again.
  const sheet = useLoad<Sheet>(c && c.status !== 'PROCESSING' ? `/api/cases/${id}/sheet?run=${c.runs[0].id}` : null)
  const tabs = useRef<HTMLDivElement>(null), actions = useRef<HTMLDivElement>(null)
  // A detail that was clicked under "Checks", to be shown on its page.
  const [place, setPlace] = useState<Place | null>(null)
  const [preparing, setPreparing] = useState(false)
  const [noReport, setNoReport] = useState<string | null>(null)
  // How often "Review this case" was pressed
  const [reviews, setReviews] = useState(0)
  useEffect(() => {
    const to = actions.current
    if (!reviews || !to) return
    to.focus({ preventScroll: true })
    // Parts above the decision can still be loading, and would push it off the screen again. A person who scrolls has the last word.
    const grown = new ResizeObserver(() => jump(to)), signs = ['wheel', 'touchstart', 'pointerdown', 'keydown']
    const stop = () => { grown.disconnect(); clearTimeout(timer); signs.forEach((s) => removeEventListener(s, stop)) }
    const timer = setTimeout(stop, 3000)
    if (to.parentElement) grown.observe(to.parentElement)
    signs.forEach((s) => addEventListener(s, stop, { passive: true }))
    return stop
  }, [reviews])

  if (error && !c) return <div className="empty"><h1>This case could not be opened</h1><p>{error}</p><Link to="/">Go to the dashboard</Link></div>
  if (!c) return <p className="loading"><Loader className="spin" aria-hidden />Opening the case</p>
  const run = c.runs[0]
  const open = c.status === 'PENDING' || c.status === 'FAILED'
  const has = (code: string) => run.findings.some((f) => f.code === code)
  const sorted = c.audit.findLast((a) => a.action === 'SORTED_BY_VENDOR')?.detail
  const saved = run.read?.notes.find((n) => n.startsWith(SAVED))
  const matches = run.findings.filter(listed)
  const held = problems(run.findings).filter((f) => !listed(f)), notes = run.findings.filter((f) => f.outcome === 'NOTE' && !listed(f)), passed = run.findings.filter((f) => f.outcome === 'PASS')
  const fine = (sheet.data?.counts?.RIGHT ?? 0) + (sheet.data?.counts?.TAKEN ?? 0)
  const show = (t: (typeof TABS)[number]) => { setTab(t); setPlace(null) }
  const onPage = (p: Place | null) => { setTab('All details'); setPlace(p); requestAnimationFrame(() => jump(tabs.current)) }
  const review = () => { show('Checks'); setReviews((n) => n + 1) }
  const report = async () => {
    setPreparing(true)
    setNoReport(null)
    try { await save(`/api/cases/${c.id}/report.pdf`, `${c.ref}-report.pdf`) } catch (e) { setNoReport((e as Error).message) }
    setPreparing(false)
  }

  return (
    <>
      <header className="page casehead">
        <div>
          <p className="crumb"><Link to="/">Dashboard</Link> / {c.ref}, received {when(c.createdAt)}{c.round > 1 && `, round ${c.round}`}</p>
          <h1>{c.vendorName ?? c.files[0]?.fileName}</h1>
          <p className="says"><StatusBadge status={c.status} owner={c.owner} />{c.status !== 'PROCESSING' && <FraudBadge c={c} />}<span>{c.summary}</span></p>
        </div>
        <div className="row">
          <button disabled={preparing} onClick={report}>{preparing ? 'Preparing report' : 'Download report'}</button>
          {open && <button className="primary" onClick={review}>Review this case</button>}
        </div>
      </header>
      {error && <ErrorNote>{error} This page goes on by itself as soon as there is an answer.</ErrorNote>}
      {noReport && <ErrorNote>The report was not made. {noReport}</ErrorNote>}
      {c.status !== 'PROCESSING' && <Standing c={c} reload={reload} />}

      {sorted && (
        <div className="notice row"><p className="grow"><b>You uploaded several vendors at once.</b> {sorted}.</p>
          <Link className="button" to={`/?batch=${c.batchId}`}>See all of them</Link></div>)}

      <div className="tabs" role="tablist" ref={tabs}>{TABS.map((t) => (
        <button key={t} role="tab" aria-selected={t === tab} onClick={() => show(t)}>{t}{t === 'Emails' && ` (${c.emails.length})`}</button>))}
      </div>

      {tab === 'Checks' && (
        <div className="case">
          <LiveRun run={run} saved={saved} vendor={c.owner === 'VENDOR'} />
          {c.status === 'PROCESSING' ? <p className="loading"><Loader className="spin" aria-hidden />The documents are being checked. The result appears here by itself.</p> : (
            <div className="result">
              {matches.length > 0 && <FraudMatch key={`fraud ${run.id}`} c={c} matches={matches} />}
              <Problems list={held} status={c.status} sheet={sheet.data} onShow={onPage} />
              {held.length === 0 && matches.length === 0 && c.status !== 'FAILED' && <p className="fine"><CircleCheck size={19} className="ok" aria-hidden />No problem was found.</p>}
              <Shared key={`shared ${run.id}`} id={c.id} run={run.id} />
              {/* What an approval does not wait for, but a person may want to know. */}
              {notes.length > 0 && <details className="more" open={held.length === 0 && matches.length === 0}><summary>{notes.length} note{notes.length === 1 ? '' : 's'}</summary><Lines list={notes} /></details>}
              {(passed.length > 0 || fine > 0) && (
                <details className="more"><summary>{fine > 0 ? `${fine} ${held.length > 0 ? 'other ' : ''}detail${fine === 1 ? '' : 's'} had no problem` : `${passed.length} check${passed.length === 1 ? '' : 's'} passed`}</summary>
                  <Lines list={passed} />
                  {sheet.data?.docs && sheet.data.docs.length > 0 && <div className="row"><Counts sheet={sheet.data} /><button onClick={() => onPage(null)}><ScanSearch size={16} aria-hidden />Show every detail on the page</button></div>}
                </details>)}
              <details className="more"><summary>Technical details</summary><Technical run={run} /></details>
              <Investigation key={`investigation ${run.id} ${c.status} ${c.owner}`} c={c} />
              {open && <div ref={actions} tabIndex={-1} className="act"><Actions key={`actions ${run.id}`} c={c} onDone={reload} onEdit={() => { show('Compare details'); setEditing(true) }}
                several={has('SEVERAL_VENDORS')} call={run.findings.find((f) => f.code === 'BANK_DETAILS_CHANGED' || f.code === 'CONTACT_DETAILS_CHANGED')} manual={has('MANUAL_READ_NEEDED')} blocked={run.findings.find((f) => f.outcome === 'VENDOR_ACTION')} alike={matches.map((f) => listed(f)!)} /></div>}
            </div>)}
        </div>)}
      {tab === 'All details' && (c.status === 'PROCESSING' ? <p className="loading"><Loader className="spin" aria-hidden />The documents are still being checked</p>
        : <AllDetails key={`details ${run.id} ${place?.box.key ?? ''}`} caseId={c.id} sheet={sheet.data} error={sheet.error} reload={sheet.reload} start={place}
          onCorrect={open ? () => { show('Compare details'); setEditing(true) } : null} />)}
      {tab === 'Compare details' && (c.status === 'PROCESSING' ? <p className="loading"><Loader className="spin" aria-hidden />The documents are still being checked</p>
        : <Compare key={`compare ${run.id}`} c={c} editing={editing && open} setEditing={setEditing} canEdit={open} onDone={() => { setEditing(false); reload() }} />)}
      {tab === 'Emails' && <Emails c={c} />}
      {tab === 'Audit trail' && (
        <section className="scroll"><table className="stack trail"><thead><tr><th>Time</th><th>Who</th><th>What</th><th>Detail</th></tr></thead>
          <tbody>{c.audit.map((a) => <tr key={a.id}><td className="nowrap">{new Date(a.at).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit', second: '2-digit' })}</td><td data-label="Who">{a.actor}</td>
            <td data-label="What">{sentence(a.action)}</td><td>{a.detail}</td></tr>)}</tbody></table></section>)}
    </>
  )
}

/** Who acts next, or who decided. While a vendor is waited for, also since when, and the reminders. */
function Standing({ c, reload }: { c: CaseDetail; reload: () => void }) {
  const waits = c.status === 'PENDING' && c.owner === 'VENDOR', asked = c.status === 'PENDING' ? c.reminders : null
  return (
    <div className="standing">
      <p className="small soft">{c.status === 'APPROVED' || c.status === 'REJECTED' ? `Decided by ${!c.decidedBy || c.decidedBy === 'Rules' ? 'the fixed rules' : c.decidedBy}.` : waits ? 'The fixed rules asked the vendor.' : `Not decided yet. A person has to look at it${asked ? ', and the vendor was asked for something as well' : ''}.`}
        {asked && !asked.reached && ` No email could reach this vendor, so there are no reminders.${waits ? ` A person takes over after ${when(asked.nextAt)}.` : ''}`}
        {asked?.reached && <> {asked.sent}{asked.sent <= asked.max && ` of ${asked.max}`} reminders sent{c.remindedAt && `, the last ${when(c.remindedAt)}`}.
          {asked.sent < asked.max ? ` The next one goes out after ${when(asked.nextAt)} if the vendor does not react.` : waits ? ` A person takes over after ${when(asked.nextAt)} if the vendor does not react.` : ' No more go out.'}
          {c.vendorSeenAt && ` The link was last opened ${when(c.vendorSeenAt)}.`}</>}</p>
      {c.waitingSince && <div className="held"><WaitingFor c={c} brief={!!c.reminders} /><RemindButton c={c} onSent={reload} /></div>}
    </div>)
}

/** Every step with the time it really took. */
function LiveRun({ run, saved, vendor }: { run: Run; saved?: string; vendor: boolean }) {
  const took = run.stages.reduce((n, s) => n + (s.startedAt && s.finishedAt ? new Date(s.finishedAt).getTime() - new Date(s.startedAt).getTime() : 0), 0) / 1000
  return (
    <section className="stages" aria-live="polite">
      <h2>Live run</h2>
      <p className="soft small">{run.finishedAt ? `Steps took ${seconds(took)} in total` : 'Running now'}{run.trigger !== 'UPLOAD' && `. ${run.trigger === 'RESUBMISSION' ? `New files from ${run.actor}` : run.trigger === 'CORRECTION' ? `After corrections by ${run.actor}` : `Run again by ${run.actor}`}`}</p>
      {saved && <p className="saved small"><b>{SAVED}</b>{saved.slice(SAVED.length)}</p>}
      <ol>{run.stages.map((s) => <StageItem key={s.code} s={s} vendor={vendor} />)}</ol>
    </section>)
}

const sentence = (code: string) => { const t = code.toLowerCase().replaceAll('_', ' '); return t[0].toUpperCase() + t.slice(1) }

function StageItem({ s, vendor }: { s: Stage; vendor: boolean }) {
  const Icon = { WAITING: Circle, RUNNING: Loader, PASSED: CircleCheck, ATTENTION: AlertTriangle, FAILED: CircleX, SKIPPED: CircleMinus }[s.status]
  const word = { WAITING: 'Waiting', RUNNING: 'Working', PASSED: 'Passed', ATTENTION: 'Needs attention', FAILED: 'Failed', SKIPPED: 'Not checked' }[s.status]
  const colour = { WAITING: 'soft', RUNNING: 'link spin', PASSED: 'ok', ATTENTION: vendor ? 'vendor' : 'person', FAILED: 'bad', SKIPPED: 'soft' }[s.status]
  // The name of the AI model stands under "Technical details".
  const summary = s.summary?.replace(/, read by .*$/s, '')
  return (
    <li className={s.status}><span title={word}><Icon size={18} className={colour} aria-label={word} /></span>
      <b>{s.title}</b><time>{duration(s.startedAt, s.finishedAt)}</time><p>{summary ?? (s.status === 'RUNNING' ? 'Working on it' : '')}</p></li>
  )
}

/** @param alike the vendors on the fraud list that this one is like */
function Actions({ c, onDone, onEdit, several, call: toCall, manual, blocked, alike }: {
  c: CaseDetail; onDone: () => void; onEdit: () => void; several: boolean; call?: Finding; manual: boolean; blocked?: Finding; alike: string[]
}) {
  const [name, setName] = useReviewer()
  const [note, setNote] = useState('')
  const [called, setCalled] = useState(false)
  // Somebody who may be a fraud does not learn why.
  const [tell, setTell] = useState(alike.length === 0)
  const [other, setOther] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const act = async (work: () => Promise<unknown>) => {
    setBusy(true)
    setError(null)
    try { await work(); onDone() } catch (e) { setError((e as Error).message) }
    setBusy(false)
  }
  const cannotApprove = c.status === 'FAILED' ? 'Run it again first' : manual ? 'Type in the details first' : blocked ? `Not possible yet: ${blocked.title}` : null
  return (
    <section className="actions">
      <h2>What do you want to do?</h2>
      {several && (c.files.length > 1 ? (
        <div className="notice row"><p className="grow">There are forms of more than one vendor in here.</p>
          <button className="primary" disabled={busy} onClick={() => act(() => post(`/api/cases/${c.id}/split`, { reviewer: name || 'Reviewer' }))}><Split size={16} aria-hidden />Make a case for each vendor</button></div>)
        : <p className="notice">This one file holds the forms of more than one vendor. Save the pages of each vendor as a file of their own and upload those.</p>)}
      <div className="row">
        <button className={manual ? 'primary' : ''} onClick={onEdit}><Pencil size={16} aria-hidden />{manual ? 'Type in the details' : 'Correct a detail'}</button>
        <button disabled={busy} onClick={() => act(() => post(`/api/cases/${c.id}/rerun`, { reviewer: name || 'Reviewer' }))}><RotateCw size={16} aria-hidden />Run again</button>
      </div>
      <details><summary>Add new files from the vendor</summary>
        <DropZone hint="A newer document replaces the old one of the same kind. Everything else is kept." onFiles={(files) => act(() => sendMore(`/api/cases/${c.id}/files`, files, (waiting) => setError(waiting ? 'There was no answer. The files are sent again by themselves.' : null)))} />
        {c.sampleVariant !== null && !['BANK_CHANGE', 'DUPLICATE_VENDOR'].includes(c.sample ?? '') && (
          <p className="small">For this sample, you can <a href={`/api/samples/${c.sample}/pdf?variant=${c.sampleVariant}&corrected=true`}>download a corrected file</a> to send back.</p>)}
      </details>
      <fieldset disabled={busy}>
        <legend>Decide yourself</legend>
        <div className="two">
          <label>Your name<input value={name} maxLength={100} onChange={(e) => setName(e.target.value)} autoComplete="name" /></label>
          <label>Reason<input value={note} maxLength={2000} onChange={(e) => setNote(e.target.value)} placeholder="For example: stamp was wrong" /></label>
        </div>
        <label className="tick"><input type="checkbox" checked={tell} onChange={(e) => setTell(e.target.checked)} />
          If I reject: put my reason and what to correct in the email to the vendor. Untick it if you suspect fraud.</label>
        {toCall && <label className="tick"><input type="checkbox" checked={called} onChange={(e) => setCalled(e.target.checked)} />
          I called the vendor on the number we already had ({toCall.evidence.find((e) => e.source === 'Number to call')?.value ?? c.onFile?.phone}) and they confirmed the new {toCall.code === 'BANK_DETAILS_CHANGED' ? 'account' : 'contact details'}.</label>}
        {alike.length > 0 && <label className="tick"><input type="checkbox" checked={other} onChange={(e) => setOther(e.target.checked)} />
          If I approve: I compared this vendor with {alike.join(' and ')} on the fraud list, and it is somebody else.</label>}
        <div className="row">
          <button className="primary" disabled={!!cannotApprove} onClick={() => act(() => post(`/api/cases/${c.id}/decision`, { run: c.runs[0].id, approve: true, reviewer: name, note, calledVendor: called, somebodyElse: other, tellVendor: tell }))}>Approve</button>
          <button className="danger" onClick={() => act(() => post(`/api/cases/${c.id}/decision`, { run: c.runs[0].id, approve: false, reviewer: name, note, calledVendor: called, tellVendor: tell }))}>Reject</button>
          {cannotApprove && <span className="soft small">{cannotApprove}</span>}
        </div>
      </fieldset>
      <ErrorNote>{error}</ErrorNote>
    </section>
  )
}

const DOC_FIELDS: [string, string, string[]][] = [
  ['GST_CERTIFICATE', 'GST certificate', ['legalName', 'gstin']],
  ['PAN_CARD', 'PAN record', ['legalName', 'pan']],
  ['TAX_DOCUMENT', 'Tax registration document', ['legalName', 'taxNumber']],
  ['BANK_PROOF', 'Cheque or bank letter', ['accountHolder', 'accountNumber', 'ifsc', 'bankCode']],
]
const YES_NO = ['signed', 'stamped', 'declaration']
const TYPES = ['Private Limited', 'Public Limited', 'LLP / Partnership', 'Sole Proprietor']

function Compare({ c, editing, setEditing, canEdit, onDone }: {
  c: CaseDetail; editing: boolean; setEditing: (b: boolean) => void; canEdit: boolean; onDone: () => void
}) {
  const [original, setOriginal] = useState<Original | null>(null)
  // Cutting them out can take a few seconds the first time, so the table does not wait for it.
  const { data: marks, error: noMarks } = useLoad<Record<string, string>>(c.status === 'PROCESSING' ? null : `/api/cases/${c.id}/marks`)
  const [lookUp, setLookUp] = useState('')
  const [fetching, setFetching] = useState(false)
  const [onlyDiff, setOnlyDiff] = useState(false)
  const [file, setFile] = useState(c.files.at(-1)?.id)
  const kind = c.files.find((f) => f.id === file)?.originalKind
  const [edits, setEdits] = useState<Record<string, string>>({})
  const [name, setName] = useReviewer()
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  // On a form that nobody can read, nobody can say what is missing or different.
  const state = (field: string) => c.blurredForm ? undefined : original?.fields?.[field]?.state
  const flagged = (field: string) => state(field) === 'DIFFERENT' || state(field) === 'MISSING'
  const differs = (r: CompareRow) => flagged(r.field) || r.documents.some((d) => d.match === 'DIFFERENT' || d.match === 'CLOSE' || d.match === 'OTHER_SCRIPT')
  const noForm = c.missingDocuments.includes('REGISTRATION_FORM')
  // Typing in a country tells the app which documents and numbers to ask for.
  const docFields = DOC_FIELDS.map(([doc, title, fields]) => [doc, title, fields.filter((f) => c.comparison.some((r) => r.field === f))] as const)
    .filter(([doc]) => doc === 'BANK_PROOF' || (doc === 'TAX_DOCUMENT') === c.foreign)
  const count = (s: string) => Object.values(original?.fields ?? {}).filter((f) => f.state === s).length
  const shown = c.comparison.filter((r) => r.field !== 'country' || c.foreign || r.form || r.documents.length > 0)
  const rows = onlyDiff ? shown.filter(differs) : shown
  const label = (f: string) => c.comparison.find((r) => r.field === f)?.label ?? f

  const fetchOriginal = async () => {
    setFetching(true)
    setError(null)
    try {
      setOriginal(await call<Original>(`/api/cases/${c.id}/original${lookUp.trim() ? `?q=${encodeURIComponent(lookUp.trim())}` : ''}`))
    } catch (e) { setError((e as Error).message) }
    setFetching(false)
  }
  const save = async () => {
    setBusy(true)
    setError(null)
    try {
      await post(`/api/cases/${c.id}/corrections`, { run: c.runs[0].id, fields: edits, reviewer: name, note: null })
      onDone()
    } catch (e) { setError((e as Error).message) }
    setBusy(false)
  }
  const input = (doc: string, field: string, current: string, taken?: string) => {
    const key = `${doc}.${field}`
    const set = (v: string) => setEdits((old) => { const n = { ...old, [key]: v }; if (v === current) delete n[key]; return n })
    const value = edits[key] ?? current
    const known = original?.fields?.[field]
    const plain = (s: string) => s.toLowerCase().replace(/[^a-z0-9]/g, '')
    const off = known?.value && !YES_NO.includes(field) && known.state !== 'OPTIONAL' && plain(value || (taken ?? '')) !== plain(known.value)
    const options = YES_NO.includes(field) ? ['yes', 'no'] : field === 'entityType' ? TYPES : field === 'requestType' ? ['New vendor', 'Change to existing details'] : null
    return (
      <label key={key} className={`${key in edits ? 'touched' : ''} ${off ? 'off' : ''}`}>{label(field)}
        {options ? <select value={value} onChange={(e) => set(e.target.value)}><option value="">{taken ? `Blank, used: ${taken}` : 'Not set'}</option>{(options.includes(value) || !value ? options : [value, ...options]).map((o) => <option key={o}>{o}</option>)}</select>
          : <input value={value} maxLength={500} onChange={(e) => set(e.target.value)} spellCheck={false} />}
        {taken && !value && !options && <small className="soft">Blank, used: {taken}</small>}
        {off && <small>Original: {known.value}</small>}
      </label>)
  }

  return (
    <div className={`compare ${editing ? 'editing' : ''}`}>
      <section className="card pad">
        <form className="toolbar" onSubmit={(e) => { e.preventDefault(); fetchOriginal() }}>
          <button className="primary" disabled={fetching}><Database size={16} aria-hidden />{fetching ? 'Fetching' : original ? 'Fetch again' : 'Fetch original details'}</button>
          <input className="lookup" value={lookUp} onChange={(e) => setLookUp(e.target.value)} placeholder="Optional: PAN, GSTIN or name" aria-label="Look up another vendor" />
          {original && <button type="button" onClick={() => setOriginal(null)}>Hide</button>}
          {!editing && <label className="tick"><input type="checkbox" checked={onlyDiff} onChange={(e) => setOnlyDiff(e.target.checked)} />Only show differences</label>}
          <span className="grow" />
          {canEdit && !editing && <button type="button" onClick={() => setEditing(true)}><Pencil size={16} aria-hidden />Correct a detail</button>}
        </form>
        {!editing && <ErrorNote>{error}</ErrorNote>}
        {original && !original.found && <p className="notice">The database has no original details for this business. Type its PAN, GSTIN, tax number or name above to look again.</p>}
        {original?.found && (
          <div className="notice">
            <p>Original details of <b>{original.legalName}</b> ({original.code}), read from the database table <span className="code">{original.table}</span> at {new Date(original.fetchedAt).toLocaleTimeString('en-IN')}. Found by {original.matchedBy}.</p>
            {!editing && (c.blurredForm ? <p>The form is too blurred or noisy to read, so it cannot be compared.</p> : count('DIFFERENT') + count('MISSING') === 0 ? <p><b>Everything matches.</b></p>
              : <p className="legend"><span className="mark changed">{count('DIFFERENT')} different</span> <span className="mark missing">{count('MISSING')} missing</span> in what the vendor sent.</p>)}
          </div>)}
        {original?.marks && original.marks.length > 0 && <div className="marks">{original.marks.map((m) => <Pair key={m.label} m={m} />)}</div>}
        {editing ? (
          <form onSubmit={(e) => { e.preventDefault(); save() }}>
            <p className="soft">Type exactly what you see in the document. All checks run again when you save, and every change goes into the audit trail.
              {!c.foreign && ' For a business outside India, fill in the country and save: PAN, GSTIN and IFSC are then no longer asked for.'}</p>
            <h3>Registration form</h3>
            <div className="fields">{c.comparison.map((r) => input('REGISTRATION_FORM', r.field, r.form ?? '', r.taken?.value))}</div>
            {docFields.map(([doc, title, fields]) => (
              <div key={doc}><h3>{title}</h3><div className="fields">{fields.map((f) =>
                input(doc, f, c.comparison.find((r) => r.field === f)?.documents.find((d) => d.type === doc)?.value ?? ''))}</div></div>))}
            <label>Your name<input value={name} maxLength={100} onChange={(e) => setName(e.target.value)} autoComplete="name" /></label>
            <ErrorNote>{error}</ErrorNote>
            <div className="row"><button className="primary" disabled={busy || Object.keys(edits).length === 0}>Save and check again</button>
              <button type="button" onClick={() => { setEdits({}); setEditing(false) }}>Cancel</button></div>
          </form>
        ) : (
          <>
            {rows.length === 0 ? <p className="soft">No differences.</p> : (
              <div className="scroll"><table className="diff stack">
                <thead><tr><th>Detail</th><th>Form from the vendor</th>{original?.found && <th>Original details</th>}<th>Other documents</th></tr></thead>
                <tbody>{rows.map((r) => (
                  <tr key={r.field}>
                    <th scope="row">{r.label}</th>
                    <td data-label="Form from the vendor"><span className={state(r.field) === 'DIFFERENT' ? 'mark changed' : state(r.field) === 'MISSING' ? 'mark missing' : ''}>{marks?.[r.field] ? 'yes' : r.form ?? r.taken?.value ?? <i>{noForm ? 'No form' : c.blurredForm ? 'Not readable' : 'Blank'}</i>}</span>
                      {r.taken && <small>Blank on the form, taken from the {r.taken.label}</small>}
                      {marks?.[r.field] && <img className="onform" src={marks[r.field]} alt={`${r.label} as it is on the form`} />}
                      {!marks && !noMarks && (r.field === 'signed' || r.field === 'stamped') && r.form === 'yes' && <small>Getting the picture</small>}
                      {state(r.field) === 'DIFFERENT' && <em>Different</em>}{state(r.field) === 'MISSING' && <em>Missing</em>}{r.corrected && <em className="typed">Typed by reviewer</em>}</td>
                    {original?.found && <td data-label="Original details">{original.fields?.[r.field]?.value ?? <i className="soft">{r.field === 'signed' || r.field === 'stamped' ? 'None in the database' : 'Not recorded'}</i>}</td>}
                    <td>{r.documents.map((d) => (
                      <div key={d.type}><span className={d.match === 'DIFFERENT' ? 'mark different' : ''}>{d.value}</span>
                        <small>{d.label}{d.match === 'DIFFERENT' ? ': different' : d.match === 'CLOSE' ? ': spelled differently' : d.match === 'OTHER_SCRIPT' ? ': another alphabet, please compare' : ''}{d.corrected && ', typed by reviewer'}</small></div>))}</td>
                  </tr>))}
                </tbody>
              </table></div>)}
          </>
        )}
      </section>
      <section className="card viewer">
        <div className="toolbar"><label>File
          <select value={file} onChange={(e) => setFile(e.target.value)}>{c.files.map((f) => <option key={f.id} value={f.id}>{f.fileName} (round {f.round})</option>)}</select></label>
          <a className="button" href={`/api/files/${file}`} target="_blank" rel="noreferrer">Open in a new tab</a>
          {kind && <a className="button" href={`/api/files/${file}/original`}><Download size={16} aria-hidden />Original {kind === 'WORD' ? 'Word file' : kind}</a>}</div>
        {kind && <p className="soft small">{kind === 'WORD' ? 'This is the content of the Word file. The layout is simpler than in Word.' : 'This is the picture, placed on a page.'}</p>}
        <iframe key={file} src={`/api/files/${file}#view=FitH`} title="Submitted document" />
      </section>
    </div>
  )
}

/** Signature or stamp: the one on the form beside the one in the database. */
function Pair({ m }: { m: MarkPair }) {
  const [cls, Icon, word] = {
    SAME: ['ok', Check, 'Matches'], DIFFERENT: ['person', AlertTriangle, 'Does not match'], MISSING: ['bad', AlertTriangle, 'Missing on the form'],
    OPTIONAL: ['note', Info, 'Not on the form, optional'], NOT_RECORDED: ['note', Info, 'On the form, none in the database'], UNCLEAR: ['person', AlertTriangle, 'Too unclear to compare'],
  }[m.state] as [string, typeof Check, string]
  const compared = m.state === 'SAME' || m.state === 'DIFFERENT'
  return (
    <figure className={m.state}>
      <figcaption><b>{m.label}</b><span className={`badge ${cls}`}><Icon size={14} aria-hidden />{word}</span></figcaption>
      <div>
        <span>{m.form ? <img src={m.form} alt={`${m.label} on the form`} /> : <i>{m.state === 'NOT_RECORDED' || m.state === 'UNCLEAR' ? 'See the file below' : 'None'}</i>}<small>On the form</small></span>
        <span>{m.original ? <img src={m.original} alt={`${m.label} in the database`} /> : <i>None</i>}<small>In the database</small></span>
      </div>
      {compared && <small>{m.likeness}% alike. {m.needed}% or more counts as a match.</small>}
    </figure>
  )
}

function Badge({ look: [cls, Icon, word] }: { look: [string, typeof Check, string] }) {
  return <span className={`badge ${cls}`}><Icon size={14} aria-hidden />{word}</span>
}

function Emails({ c }: { c: CaseDetail }) {
  if (c.emails.length === 0) return <p className="soft">No email has been written yet.</p>
  return (
    <section className="findings">{c.emails.map((m) => (
      <article key={m.id} className="card pad email">
        <Badge look={vendorMail(m)} />
        <h3>{m.subject}</h3>
        <p className="soft small">To: {m.to ?? 'no valid address, so contact the vendor another way'}, {when(m.createdAt)}. <Link to={`/mailboxes?address=${encodeURIComponent(m.to ?? 'none')}`}>See it in Mailboxes</Link></p>
        <EmailBody text={m.body} />
        <CopyNote m={m} />
      </article>))}
    </section>
  )
}
