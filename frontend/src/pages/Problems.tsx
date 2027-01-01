import { useState } from 'react'
import { AlertTriangle, Check, CircleX, Info, ScanEye, UserRoundSearch } from 'lucide-react'
import type { Finding, Outcome, Run, Sheet, SheetBox, SheetDoc, Status } from '../api'
import { Marked, nearly } from '../compare'
import { SafePicture } from '../ui'
import { STATES } from './AllDetails'

export const LOOK: Record<Outcome, [string, typeof Check, string]> = {
  REJECT: ['bad', CircleX, 'Reason to reject'], REVIEW: ['person', UserRoundSearch, 'A person must judge'],
  VENDOR_ACTION: ['vendor', AlertTriangle, 'The vendor must fix'], NOTE: ['note', Info, 'Note'], PASS: ['ok', Check, 'Passed'],
}
const ORDER: Outcome[] = ['REJECT', 'REVIEW', 'VENDOR_ACTION']

/** What holds a case up, the most serious first. */
export const problems = (all: Finding[]) => ORDER.flatMap((o) => all.filter((f) => f.outcome === o))

export interface Place { doc: SheetDoc; box: SheetBox }

/** The boxes on the pages that a check is about. */
function places(f: Finding, sheet: Sheet | null): Place[] {
  const keys = sheet?.findings?.find((x) => x.code === f.code && x.title === f.title)?.keys ?? []
  return keys.flatMap((key) => (sheet?.docs ?? []).flatMap((doc) => doc.boxes.filter((b) => b.key === key).map((box) => ({ doc, box }))))
}

/** Every problem in a box of its own: what is wrong, the values that do not fit, and the part of the page they are on. */
export function Problems({ list, status, sheet, onShow }: { list: Finding[]; status: Status; sheet: Sheet | null; onShow: (p: Place) => void }) {
  if (list.length === 0) return null
  const mixed = new Set(list.map((f) => f.outcome)).size > 1
  const what = status === 'APPROVED' || status === 'REJECTED' ? 'found' : list.every((f) => f.outcome === 'VENDOR_ACTION') ? 'to fix' : 'to judge'
  return (
    <section className="problems">
      <h2>{list.length} problem{list.length === 1 ? '' : 's'} {what}</h2>
      {list.map((f, i) => {
        const where = places(f, sheet), shown = where.filter((p) => p.box.box && p.box.page && p.doc.fileId)
        const [cls, Icon, word] = LOOK[f.outcome]
        return (
          <article key={f.code + i} className="card prob">
            <div>
              <header><h3>{f.title}</h3>
                {shown.length > 0 && <button onClick={() => onShow(shown[0])}><ScanEye size={18} aria-hidden />Show on the page</button>}</header>
              {mixed && <span className={`badge ${cls}`}><Icon size={14} aria-hidden />{word}</span>}
              <p>{f.explanation}</p>
              <Values f={f} docs={sheet?.docs ?? []} />
            </div>
            {shown.length > 0 && <Crop places={shown} />}
          </article>)
      })}
    </section>
  )
}

/** "Before  ->  after" is one line in a finding, and two sides here. */
const ARROW = /^(.*?) {2}-> {2}(.*)$/s
const SIDES: Record<string, [string, string]> = { SPELLING: ['as written', 'probably'], ORIGINAL_DIFFERS: ['in our records', 'on the form'], VENDOR_DETAILS_CHANGED: ['in our records', 'on the form'] }

function Values({ f, docs }: { f: Finding; docs: SheetDoc[] }) {
  // "Form" is on page 1, and so on. Without the page, somebody would have to look for it.
  const page = (source: string) => {
    const doc = docs.find((d) => d.used && !d.missing && (source === 'Form' ? d.type === 'REGISTRATION_FORM' : d.title === source))
    return doc ? `${source}, page ${doc.firstPage}` : source
  }
  const groups: { name: string; value: string }[][] = []
  const plain: { name: string; value: string }[] = []
  for (const e of f.evidence) {
    if (!e.value) continue
    const two = ARROW.exec(e.value)
    if (two) groups.push([{ name: `${e.source} ${SIDES[f.code]?.[0] ?? 'before'}`, value: two[1] }, { name: `${e.source} ${SIDES[f.code]?.[1] ?? 'now'}`, value: two[2] }])
    else plain.push({ name: page(e.source), value: e.value })
  }
  if (plain.length > 0) groups.unshift(plain)
  return (
    <>{groups.map((g, i) => {
      // Everything is held against the first one, which is mostly the form.
      const twin = (at: number) => (at > 0 ? (nearly(g[at].value, g[0].value) ? g[0].value : undefined) : g.slice(1).find((o) => nearly(o.value, g[0].value))?.value)
      return <dl key={i} className="values">{g.map((v, j) => (
        <div key={j}><dt>{v.name}</dt><dd className={v.value.length > 42 ? 'long' : /\d/.test(v.value) ? 'number' : ''}><Marked text={v.value} other={twin(j)} /></dd></div>))}</dl>
    })}</>)
}

/** The strip of the page with the first of these details, and a frame around each that is on it. */
function Crop({ places: all }: { places: Place[] }) {
  const [size, setSize] = useState<[number, number] | null>(null)
  const [gone, setGone] = useState(false)
  // On a phone the whole width would be too small to read, so only the part around the detail is there.
  const [narrow] = useState(() => matchMedia('(max-width: 760px)').matches)
  if (gone) return null
  const { doc, box } = all[0], page = box.page!, [top, left, bottom, right] = box.box!
  const height = Math.min(1, Math.max(0.11, bottom - top + 0.07)), y = Math.min(1 - height, Math.max(0, (top + bottom - height) / 2))
  const width = narrow ? Math.min(1, Math.max(0.55, right - left + 0.1)) : 1, x = Math.min(1 - width, Math.max(0, (left + right - width) / 2))
  const on = all.filter((p) => p.doc.fileId === doc.fileId && p.box.page === page && p.box.box![0] >= y && p.box.box![2] <= y + height)
  return (
    <div className="crop" style={size ? { aspectRatio: `${size[0] * width} / ${size[1] * height}` } : { height: 130 }}>
      <SafePicture src={`/api/files/${doc.fileId}/page/${page}`} alt={`${doc.title}, page ${page}: the place with ${box.label}`} loading="lazy" onGone={() => setGone(true)}
        onLoad={(e) => setSize([e.currentTarget.naturalWidth, e.currentTarget.naturalHeight])}
        // Safari loads it only when its place can be seen. So it takes its real place, mostly far above the strip, when it is there.
        style={size ? { width: `${100 / width}%`, left: `${(-100 * x) / width}%`, top: `${(-100 * y) / height}%` } : { inset: 0, opacity: 0 }} />
      {size && on.map((p) => {
        const [t, l, b, r] = p.box.box!
        return <i key={p.box.key} className={`frame ${STATES[p.box.state].cls}`} style={{ top: `${(100 * (t - y)) / height}%`, left: `${(100 * (l - x)) / width}%`, height: `${(100 * (b - t)) / height}%`, width: `${(100 * (r - l)) / width}%` }} />
      })}
    </div>
  )
}

/** Notes and passed checks, one line each. */
export function Lines({ list }: { list: Finding[] }) {
  return (
    <ul className="lines">{list.map((f, i) => {
      const [cls, Icon] = LOOK[f.outcome]
      return (
        <li key={f.code + i}><Icon size={17} className={cls} aria-hidden />
          <div><b>{f.title}</b><p>{f.explanation}</p><Values f={f} docs={[]} /></div></li>)
    })}</ul>)
}

const TYPES: Record<string, string> = {
  REGISTRATION_FORM: 'Vendor registration form', GST_CERTIFICATE: 'GST registration certificate', PAN_CARD: 'PAN record', BANK_PROOF: 'Cancelled cheque or bank letter', TAX_DOCUMENT: 'Tax registration document',
}

/** Who read what, for somebody who wants to know how it works. */
export function Technical({ run }: { run: Run }) {
  const read = run.read
  if (!read) return <p className="soft">Nothing has been read yet.</p>
  return (
    <dl className="technical">
      <div><dt>Read by</dt><dd>{read.method}</dd></div>
      {read.docs.map((d, i) => (
        <div key={i}><dt>{TYPES[d.type] ?? d.note ?? 'Another paper'}</dt><dd>Page {d.page} of {d.fileName}, read by {d.readBy}{d.legibility !== 'good' && `, ${d.legibility}`}</dd></div>))}
      {read.unreadPages.length > 0 && <div><dt>Not read</dt><dd>{read.unreadPages.join(', ')}</dd></div>}
      {read.notes.length > 0 && <div><dt>Notes</dt><dd>{read.notes.map((n) => <p key={n}>{n}</p>)}</dd></div>}
      {run.error && <div><dt>Error</dt><dd>{run.error}</dd></div>}
    </dl>)
}
