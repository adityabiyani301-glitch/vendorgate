import { useRef, useState } from 'react'
import { AlertTriangle, Check, CircleHelp, CircleX, Copy, Minus, ScanEye, ScanText, ShieldAlert, UserRoundSearch, ZoomIn, ZoomOut } from 'lucide-react'
import { post, type BoxState, type Sheet, type SheetBox, type SheetDoc } from '../api'
import { ErrorNote, SafePicture, Wait } from '../ui'

export const STATES: Record<BoxState, { cls: string; icon: typeof Check; word: string; many: string; why: string }> = {
  FRAUD: { cls: 'fraud', icon: ShieldAlert, word: 'Fraud list', many: 'as on the fraud list', why: 'A vendor on the fraud list has the same or nearly the same' },
  WRONG: { cls: 'bad', icon: CircleX, word: 'Wrong', many: 'wrong', why: 'The vendor has to correct it' },
  MISSING: { cls: 'miss', icon: AlertTriangle, word: 'Missing', many: 'missing', why: 'It has to be there and is not' },
  CHECK: { cls: 'person', icon: UserRoundSearch, word: 'Look at it', many: 'to look at', why: 'It may be fine, but a person should look' },
  RIGHT: { cls: 'ok', icon: Check, word: 'Matches', many: 'match', why: 'A check confirmed it' },
  TAKEN: { cls: 'taken', icon: Copy, word: 'On another document', many: 'on another document', why: 'Blank here, but another document shows it' },
  READ: { cls: 'note', icon: ScanText, word: 'Not checked', many: 'not checked', why: 'There is nothing to check it against' },
  BLANK: { cls: 'blank', icon: Minus, word: 'Empty, optional', many: 'empty, optional', why: 'Nothing is there, and that is allowed' },
}
const ORDER = Object.keys(STATES) as BoxState[]
const PROBLEMS: BoxState[] = ['FRAUD', 'WRONG', 'MISSING', 'CHECK']
const isProblem = (b: SheetBox) => PROBLEMS.includes(b.state)
const problems = (d: SheetDoc) => Math.max(d.missing || d.blurred ? 1 : 0, d.boxes.filter(isProblem).length)

const scrollTo = (within: HTMLElement | null, key: string, block: 'center' | 'nearest') =>
  within?.querySelector(`[data-key="${CSS.escape(key)}"]`)?.scrollIntoView({ block, behavior: 'smooth' })

/** "2 wrong, 1 missing" with the colours of the boxes. */
export function Counts({ sheet }: { sheet: Sheet }) {
  const some = PROBLEMS.filter((s) => sheet.counts?.[s])
  if (some.length === 0) return <span className="badge ok"><Check size={14} aria-hidden />No detail is wrong or missing</span>
  return <>{some.map((s) => { const { cls, icon: Icon, many } = STATES[s]; return <span key={s} className={`badge ${cls}`}><Icon size={14} aria-hidden />{sheet.counts![s]} {many}</span> })}</>
}

/** @param start a detail that was clicked somewhere else, to begin with */
export function AllDetails({ caseId, sheet, error, reload, onCorrect, start }: {
  caseId: string; sheet: Sheet | null; error: string | null; reload: () => void; onCorrect: (() => void) | null; start: { doc: SheetDoc; box: SheetBox } | null
}) {
  const [docKey, setDocKey] = useState<string | null>(start?.doc.key ?? null)
  // Until somebody chooses, a document with problems shows only those.
  const [choice, setFilter] = useState<BoxState | 'PROBLEMS' | 'ALL' | null>(null)
  const [active, setActive] = useState<string | null>(start?.box.key ?? null)
  const [zoom, setZoom] = useState(false)
  const [busy, setBusy] = useState(false)
  const [failed, setFailed] = useState<string | null>(null)
  const pages = useRef<HTMLDivElement>(null)
  const list = useRef<HTMLOListElement>(null)
  const docs = sheet?.docs ?? []
  const doc = docs.find((d) => d.key === docKey) ?? docs.find((d) => (d.blurred || d.boxes.some(isProblem)) && !d.missing) ?? docs[0]
  // The pictures of the pages come in one after the other, so the place is looked for once they are there.
  const loaded = () => { if (active && start?.box.key === active) scrollTo(pages.current, active, 'center') }

  if (error && !sheet) return <ErrorNote>{error}</ErrorNote>
  if (!sheet) return <Wait>Going through every detail</Wait>

  const lookCloser = async () => {
    setBusy(true)
    setFailed(null)
    try { await post(`/api/cases/${caseId}/look`, {}); reload() } catch (e) { setFailed((e as Error).message) }
    setBusy(false)
  }
  const more = (sheet.short?.length ?? 0) > 0 || docs.length === 0
  const ask = more && sheet.files.length > 0 && (
    <div className="notice row"><p className="grow">{docs.length === 0 ? 'Nothing could be read from these files yet.' : `Only the usual details were read from ${sheet.short!.length === 1 ? sheet.short![0] : `${sheet.short!.length} files`}.`}
      {sheet.aiReady ? ' AI can go through the pages again and list everything that is on them. The decision stays as it is.' : ' AI reading is off, so the other details cannot be listed.'}</p>
      {sheet.aiReady && docs.length > 0 && <button className="primary" disabled={busy} onClick={lookCloser}><ScanEye size={16} className={busy ? 'spin' : ''} aria-hidden />{busy ? 'Reading, this takes up to a minute' : 'List every detail'}</button>}</div>)

  if (!doc) return <section className="card pad">{ask}<ErrorNote>{failed}</ErrorNote><Pages files={sheet.files} /></section>

  const numbers = new Map(doc.boxes.filter(isProblem).map((b, i) => [b.key, i + 1]))
  const filter = choice ?? (numbers.size > 0 && (!start || numbers.has(start.box.key) || doc.key !== start.doc.key) ? 'PROBLEMS' : 'ALL')
  const shown = doc.boxes.filter((b) => filter === 'ALL' || (filter === 'PROBLEMS' ? isProblem(b) : b.state === filter))
  const present = ORDER.filter((s) => doc.boxes.some((b) => b.state === s))
  const choose = (key: string, from: 'page' | 'list') => {
    setActive(key)
    const other = from === 'page' ? list.current : pages.current
    requestAnimationFrame(() => scrollTo(other, key, from === 'page' ? 'center' : 'nearest'))
  }
  // A document that is missing has no page to show.
  const count = doc.fileId ? Array.from({ length: Math.max(0, doc.lastPage - doc.firstPage + 1) }, (_, i) => doc.firstPage + i) : []

  return (
    <section className="sheet">
      {ask}
      <ErrorNote>{failed}</ErrorNote>
      <div className="docs" role="group" aria-label="Documents">{docs.map((d) => (
        <button key={d.key} aria-pressed={d === doc} onClick={() => { setDocKey(d.key); setFilter(null); setActive(null) }}>
          <span>{d.title}<small>{d.missing ? 'Not in this upload' : `${d.fileName}${d.firstPage > 1 || d.lastPage > d.firstPage ? `, page ${d.firstPage}${d.lastPage > d.firstPage ? ` to ${d.lastPage}` : ''}` : ''}`}</small></span>
          {!d.used && problems(d) === 0 ? null : problems(d) > 0 ? <b className={d.boxes.some((b) => b.state === 'FRAUD') ? 'fraud' : d.missing || d.blurred || d.boxes.some((b) => b.state === 'WRONG') ? 'bad' : d.boxes.some((b) => b.state === 'MISSING') ? 'miss' : 'person'}>{d.missing ? 'Missing' : d.blurred ? 'Not readable' : problems(d)}</b> : <Check size={16} className="fine" aria-label="Nothing wrong" />}
        </button>))}</div>

      <div className={`details ${count.length === 0 ? 'alone' : ''}`}>
        {count.length > 0 && (
          <div className="card paper">
            <div className="row"><b className="grow">{doc.title}</b>
              <button onClick={() => setZoom(!zoom)}>{zoom ? <ZoomOut size={16} aria-hidden /> : <ZoomIn size={16} aria-hidden />}{zoom ? 'Smaller' : 'Larger'}</button></div>
            <div className={`pages ${zoom ? 'zoom' : ''}`} ref={pages}>{count.map((n) => (
              <div className="sheetpage" key={`${doc.fileId}${n}`}>
                <SafePicture src={`/api/files/${doc.fileId}/page/${n}`} alt={`Page ${n} of ${doc.fileName}`} onLoad={loaded} />
                {shown.filter((b) => b.page === n && b.box).map((b) => (
                  <button key={b.key} data-key={b.key} className={`spot ${STATES[b.state].cls} ${active === b.key ? 'active' : ''}`} onClick={() => choose(b.key, 'page')}
                    title={`${b.label}: ${STATES[b.state].word}`} aria-label={`${numbers.has(b.key) ? `${numbers.get(b.key)}, ` : ''}${b.label}: ${STATES[b.state].word}`}
                    style={{ top: `${b.box![0] * 100}%`, left: `${b.box![1] * 100}%`, height: `${(b.box![2] - b.box![0]) * 100}%`, width: `${(b.box![3] - b.box![1]) * 100}%` }}>
                    {numbers.has(b.key) && <i className={b.numberBefore ? 'before' : undefined}>{numbers.get(b.key)}</i>}</button>))}
              </div>))}</div>
          </div>)}

        <div className="card pad found">
          {doc.boxes.length > 0 && <div className="filters" role="group" aria-label="Which details to show">
            <button aria-pressed={filter === 'ALL'} onClick={() => setFilter('ALL')}>All {doc.boxes.length}</button>
            {numbers.size > 0 && <button aria-pressed={filter === 'PROBLEMS'} onClick={() => setFilter('PROBLEMS')}>Only problems</button>}
            {present.map((s) => { const { cls, icon: Icon, many, why } = STATES[s]; return (
              <button key={s} className={cls} title={why} aria-pressed={filter === s} onClick={() => setFilter(filter === s ? 'ALL' : s)}><Icon size={14} aria-hidden />{doc.boxes.filter((b) => b.state === s).length} {many}</button>) })}
          </div>}
          {doc.missing && <p className="notice">{doc.boxes.length > 0 ? 'There is no registration form in this upload. This is what it has to show, and what the other documents already say.' : 'This document is not in the upload, and it is needed.'}</p>}
          {doc.blurred && <p className="notice">{count.length > 1 ? 'These pages are' : 'This page is'} too blurred or noisy to read. {doc.boxes.length > 0 ? 'What is listed here may be wrong.' : 'Nothing was taken from here.'}{doc.type !== 'OTHER' && ' The vendor has to send a better copy.'}</p>}
          {doc.blurred && onCorrect && <p className="small soft hint">Can you read it? <button className="text" onClick={onCorrect}>Type in the details</button> and all checks run again.</p>}
          {!doc.used && <p className="notice">A newer copy of this document was sent, so this one no longer counts.{numbers.size > 0 && ' What it has in common with a vendor on the fraud list is still marked.'}</p>}
          {onCorrect && numbers.size > 0 && doc.used && !doc.blurred && <p className="small soft hint">Read wrongly? <button className="text" onClick={onCorrect}>Correct a detail</button> and all checks run again.</p>}
          <ol ref={list}>{shown.map((b) => <Row key={b.key} b={b} n={numbers.get(b.key)} active={active === b.key} onChoose={() => choose(b.key, 'list')} />)}</ol>
          {shown.length === 0 && !doc.missing && !doc.blurred && <p className="soft">Nothing here.</p>}
        </div>
      </div>
    </section>
  )
}

function Row({ b, n, active, onChoose }: { b: SheetBox; n?: number; active: boolean; onChoose: () => void }) {
  const { cls, icon: Icon, word } = STATES[b.state]
  const foreign = b.printed && b.english && b.english.toLowerCase() !== b.label.toLowerCase() ? `${b.printed} (${b.english})` : b.printed
  const other = foreign && foreign.toLowerCase().replace(/\W/g, '') !== b.label.toLowerCase().replace(/\W/g, '') ? foreign : null
  return (
    <li data-key={b.key} className={`${cls} ${active ? 'active' : ''}`}>
      <button onClick={onChoose} disabled={!b.box} title={b.box ? 'Show it on the page' : undefined}>
        <span className="no">{n ?? <Icon size={14} aria-hidden />}</span>
        <span className="what"><small>{b.label}{other && <span className="soft">, on the page: {other}</span>}</small>
          <b>{b.value ?? (b.state === 'TAKEN' ? 'Blank' : b.state === 'BLANK' ? 'Empty' : 'Nothing here')}</b></span>
        <span className={`badge ${cls}`}><Icon size={13} aria-hidden />{word}</span>
      </button>
      {isProblem(b) ? b.notes.map((t) => <p key={t}>{t}</p>) : b.notes.length > 0 && <p>{b.notes.join(' ')}</p>}
      {b.state === 'READ' && b.notes.length === 0 && <p><CircleHelp size={13} aria-hidden />No rule or record to check it against.</p>}
      {!b.box && b.state !== 'BLANK' && b.page === null && b.value && <p>Its place on the page is not known.</p>}
    </li>
  )
}

/** All pages as pictures, without boxes */
export function Pages({ files }: { files: Sheet['files'] }) {
  return <div className="pages">{files.flatMap((f) => Array.from({ length: f.pages }, (_, i) => (
    <div className="sheetpage" key={`${f.id}${i}`}><SafePicture src={`/api/files/${f.id}/page/${i + 1}`} alt={`Page ${i + 1} of ${f.fileName}`} loading="lazy" /></div>)))}</div>
}
