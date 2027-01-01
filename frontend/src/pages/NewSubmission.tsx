import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { CircleCheck, CircleDashed, Download, Loader, Play } from 'lucide-react'
import { call, callAgain, Failed, newId, NOBODY_THERE, useLoad, type AppStatus, type Recognised, type Sample, type TrySample } from '../api'
import { useChosen, type Chosen, type Mode } from '../chosen'
import { FileList } from '../FileList'
import { DropZone, ErrorNote, StatusBadge, folderOf, inOneGo, isAccepted, isTooLarge, load, pathOf, remember, remembered, unreadable, Wait } from '../ui'

interface Refused { fileName: string; reason: string }
const HINTS: Record<Mode, string | undefined> = {
  one: undefined,
  many: 'Files of different vendors, hundreds are fine. Papers that belong to the same vendor are put together.',
  folder: 'Every PDF, JPEG, PNG and Word file in it is taken, also from the folders inside.',
}
const NEEDED = [['REGISTRATION_FORM', 'Vendor registration form'], ['GST_CERTIFICATE', 'GST registration certificate'], ['PAN_CARD', 'PAN record'], ['BANK_PROOF', 'Cancelled cheque or bank letter']] as const
const MAX_BYTES = 45 * 1024 * 1024

const some = (files: File[]) => files.slice(0, 3).map(pathOf).join(', ') + (files.length > 3 ? ` and ${files.length - 3} more` : '')

/** What the server recognised in a file that is not sent yet, or why it cannot be used. */
const known = new WeakMap<File, Recognised & { problem?: string }>()
const isPicture = (f: File) => /\.(jpe?g|png)$/i.test(f.name)

/** The id of the case that a list of files becomes. It stays the same however often the list has to be sent until an answer comes through. */
const cases = new WeakMap<Chosen[], string>()

/**
 * Looks through the chosen files, one after the other. A picture says nothing without AI, so it is not even asked about.
 *
 * @param sending true while the files are on their way. A slow connection is needed for that alone
 */
function useRecognised(items: Chosen[], on: boolean, sending: boolean) {
  const [, redraw] = useState(0)
  useEffect(() => {
    if (!on || sending) return
    let stopped = false
    const stop = new AbortController()
    const look = async () => {
      for (const { file } of items) {
        if (stopped) return
        if (known.has(file) || isPicture(file)) continue
        const body = new FormData()
        body.append('file', file)
        try {
          known.set(file, await call<Recognised>('/api/recognise', { method: 'POST', body, signal: stop.signal }))
        } catch (e) {
          if (stopped) return
          known.set(file, { papers: [], unsure: 1, problem: e instanceof Failed && !e.again ? e.message : undefined })
        }
        if (!stopped) redraw((n) => n + 1)
      }
    }
    void look()
    return () => {
      stopped = true
      stop.abort()
    }
  }, [items, on, sending])
  return {
    found: (type: string) => {
      for (const { file } of items) {
        const paper = known.get(file)?.papers.find((p) => p.type === type)
        if (paper) return `Found in ${file.name}, page ${paper.page}`
      }
      return null
    },
    busy: on && items.some(({ file }) => !known.has(file) && !isPicture(file)),
    unsure: items.reduce((n, { file }) => n + (isPicture(file) ? 1 : known.get(file)?.unsure ?? 0), 0),
    problems: items.flatMap(({ file }) => known.get(file)?.problem ?? []),
  }
}

export default function NewSubmission() {
  const go = useNavigate()
  const { items, mode, turn, setMode, setItems, add: addItems } = useChosen()
  const files = items.map((i) => i.file)
  const [deep, setDeep] = useState(false)
  const [slow, setSlow] = useState(() => remembered('slow') !== 'no')
  const [sent, setSent] = useState<number | null>(null)
  const [waiting, setWaiting] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [done, setDone] = useState<{ batch: string; accepted: number; refused: Refused[] } | null>(null)
  const status = useLoad<AppStatus>('/api/status').data
  // More files than one vendor can send in one go have to be from several.
  const bulk = mode !== 'one' || files.length > (status?.maxFiles ?? 25)
  const seen = useRecognised(items, !bulk, sent !== null)
  const samples = useLoad<Sample[]>('/api/samples')
  const tries = useLoad<TrySample[]>('/api/try-samples')
  /** Why a large download cannot be had at the moment. */
  const [noFile, setNoFile] = useState<string | null>(null)

  const add = (more: File[]) => {
    setError(null)
    setDone(null)
    const bad = more.filter((f) => !isAccepted(f))
    const large = more.filter((f) => isAccepted(f) && isTooLarge(f))
    const good = more.filter((f) => isAccepted(f) && !isTooLarge(f))
    const there = (f: File) => files.some((o) => pathOf(o) === pathOf(f) && o.size === f.size)
    const fresh = good.filter((f) => !there(f))
    const problems: string[] = []
    if (bad.length) problems.push(`Left out: ${some(bad)}. Only PDF, JPEG, PNG and Word (.docx) files can be read.${bad.some((f) => /\.doc$/i.test(f.name)) ? ' Open an old .doc file in Word and save it as .docx.' : ''}`)
    if (large.length) problems.push(`Too large: ${some(large)}. Each file can be up to 10 MB.`)
    if (!problems.length && fresh.length < good.length) problems.push(`${good.length - fresh.length === 1 ? `${pathOf(good.find(there)!)} is` : `${good.length - fresh.length} files are`} already in the list.`)
    if (problems.length) setError(problems.join(' '))
    if (fresh.length) addItems(fresh)
  }

  const submit = async () => {
    setError(null)
    setSent(0)
    try {
      if (!bulk) {
        const body = await inOneGo(files, 'Remove it from the list or choose it again.')
        body.set('deepRead', String(deep))
        body.set('stepMode', String(slow))
        const mine = cases.get(items) ?? newId()
        cases.set(items, mine)
        body.set('id', mine)
        const { id } = await callAgain<{ id: string }>('/api/cases', { method: 'POST', body }, setWaiting)
        setItems([])
        go(`/cases/${id}`)
        return
      }
      // Hundreds of files are sent in small groups. When all are there, the server sorts them by vendor.
      const batch = newId()
      const refused: Refused[] = []
      let accepted = 0
      let rest = files
      while (rest.length) {
        let n = 0, bytes = 0
        while (n < rest.length && n < Math.min(10, status?.maxFiles ?? 10) && (n === 0 || bytes + rest[n].size < MAX_BYTES)) bytes += rest[n++].size
        const body = new FormData(), folders: string[] = []
        for (const f of rest.slice(0, n)) {
          const file = await load(f)
          if (!file) { refused.push({ fileName: f.name, reason: unreadable(f) }); continue }
          body.append('files', file)
          folders.push(folderOf(f) ?? '')
        }
        if (folders.length > 0) {
          if (files.some((f) => folderOf(f) !== null)) body.set('folders', JSON.stringify(folders))
          body.set('deepRead', String(deep))
          const r = await callAgain<{ accepted: number; refused: Refused[] }>(`/api/uploads/${batch}/files`, { method: 'POST', body }, setWaiting)
          accepted += r.accepted
          refused.push(...r.refused)
        }
        rest = rest.slice(n)
        setSent(files.length - rest.length)
      }
      if (accepted > 0) await callAgain(`/api/uploads/${batch}/start`, { method: 'POST' }, setWaiting)
      setItems([])
      if (refused.length === 0) go(`/?batch=${batch}`)
      else setDone({ batch, accepted, refused })
    } catch (e) {
      setError((e as Error).message)
    }
    setWaiting(false)
    setSent(null)
  }

  const head = <header className="page"><h1>New submission</h1></header>
  // The samples stand above the upload. If they came in later, they would push it away right under the mouse.
  if (!tries.data && !tries.error && !tries.late) return <>{head}<Wait>Loading the samples</Wait></>

  return (
    <>
      {head}

      <header className="page sub first">
        <div><h2>Try a sample</h2><p className="small">Made-up vendors. The AI reading is saved, and every check runs live.</p></div>
        <label className="switch" title="The times shown stay real"><input type="checkbox" role="switch" checked={slow} onChange={(e) => { setSlow(e.target.checked); remember('slow', e.target.checked ? 'yes' : 'no') }} />
          Pause at each step so people can follow</label></header>
      <ErrorNote>{tries.error}</ErrorNote>
      <div className="sam">{tries.data?.filter((t) => t.group !== 'EDGE').map((t) => <TryCard key={t.code} t={t} slow={slow} />)}</div>
      <details className="fold"><summary>Thirteen edge cases</summary>
        <p className="soft small">Awkward ones, each of a different kind and each with a vendor of its own.</p>
        <div className="sam">{tries.data?.filter((t) => t.group === 'EDGE').map((t) => <TryCard key={t.code} t={t} slow={slow} />)}</div></details>

      <header className="page sub"><h2>Upload documents</h2>
        <div className="segments" role="group" aria-label="Kind of upload">
          <button aria-pressed={mode === 'one'} onClick={() => setMode('one')}>One vendor</button>
          <button aria-pressed={mode === 'many'} onClick={() => setMode('many')}>Many vendors</button>
          <button aria-pressed={mode === 'folder'} onClick={() => setMode('folder')}>A whole folder</button>
        </div></header>
      <section className="up">
        <div className={files.length > 0 ? 'filled' : undefined}>
          <DropZone onFiles={add} hint={HINTS[mode]} folder={mode === 'folder'} />
          {files.length > 0 && <FileList items={items} turn={turn} onChange={setItems} sent={bulk ? sent : sent === null ? null : 0} />}
          <ErrorNote>{error}</ErrorNote>
          {!bulk && seen.problems.map((p) => <ErrorNote key={p}>{p}. It will not be accepted.</ErrorNote>)}
          {done && (
            <div className="notice">
              <p><b>{done.accepted} accepted, {done.refused.length} could not be used:</b></p>
              <ul>{done.refused.map((r) => <li key={r.reason}>{r.reason}</li>)}</ul>
              {done.accepted > 0 && <button className="primary" onClick={() => go(`/?batch=${done.batch}`)}>See the accepted ones</button>}
            </div>)}
        </div>
        <aside>
          <h3>{bulk ? 'What we need from each vendor' : 'What we need'}</h3>
          <ul>{NEEDED.map(([type, label]) => {
            const found = bulk ? null : seen.found(type)
            return (
              <li key={type} className={found ? 'found' : undefined}>{found ? <CircleCheck size={18} aria-hidden /> : <CircleDashed size={18} aria-hidden />}
                <span>{label}{!bulk && <small>{found ?? (seen.busy ? 'Looking through the files' : files.length > 0 && seen.unsure > 0 ? 'Not recognised yet' : 'Not added yet')}</small>}</span></li>)
          })}</ul>
          {!bulk && seen.unsure > 0 && !seen.busy && <p className="small soft">{seen.unsure === 1 ? 'One page is' : `${seen.unsure} pages are`} a picture or in a design of its own. AI reads that after you have sent it.</p>}
          {bulk && files.length > 0 && <p className="small soft">Every vendor gets a case and an email of their own.</p>}
          <p className="small soft">Vendor outside India? Send the form, a tax document and a bank letter.</p>
          {mode === 'one' && files.length > 4 && <p className="small soft">If these files are from more than one vendor, each vendor gets a case of their own.</p>}
          {!bulk && status?.aiReady && files.length > 0 && (
            <label className="tick small"><input type="checkbox" checked={deep} onChange={(e) => setDeep(e.target.checked)} />
              Also look at every page with AI. This finds edited PDFs where the hidden text differs from what is printed.</label>)}
          <button className="primary" onClick={submit} disabled={sent !== null || files.length === 0}>
            {sent !== null ? (waiting ? 'No answer, trying again' : bulk ? `Sending, ${sent} done` : 'Sending') : !bulk ? 'Check this vendor' : files.length === 0 ? 'Check these vendors' : `Check ${files.length} file${files.length > 1 ? 's' : ''}`}</button>
        </aside>
      </section>

      <header className="page sub">
        <div><h2>Samples with the expected result</h2><p className="small">For testing. Each shows one situation, and the answer to expect stands beside it.</p></div>
        <div className="row"><LargeFile href="/api/samples/test-cases.zip" say={setNoFile}>413 test cases with a checklist</LargeFile>
          <LargeFile href="/api/samples/foreign-test-cases.zip" say={setNoFile}>58 foreign cases in 7 languages</LargeFile>
          <LargeFile href="/api/samples/pack.zip" say={setNoFile}>These samples as 225 files</LargeFile></div>
      </header>
      <ErrorNote>{noFile}</ErrorNote>
      <ErrorNote>{samples.error}</ErrorNote>
      <div className="sam wide">{samples.data?.map((s) => <SampleCard key={s.id} s={s} aiReady={status?.aiReady ?? true} slow={slow} />)}</div>
    </>
  )
}

/** Online, only a few of these files can go out in a day. So the server is asked first. With a plain link its no would take the place of the page. */
function LargeFile({ href, say, children }: { href: string; say: (problem: string | null) => void; children: string }) {
  const [asking, setAsking] = useState(false)
  const get = async () => {
    setAsking(true)
    say(null)
    const answer = await fetch(href, { method: 'HEAD' }).catch(() => null)
    setAsking(false)
    if (answer?.ok) window.location.assign(href)
    else say(answer?.status === 429 ? 'The large sample files were downloaded too often today. Try again tomorrow.' : NOBODY_THERE)
  }
  return (
    <a className="button" href={href} aria-busy={asking} onClick={(e) => {
      // A new tab or a file that is saved under another name is up to the browser.
      if (e.ctrlKey || e.metaKey || e.shiftKey || e.altKey) return
      e.preventDefault()
      if (!asking) get()
    }}>{asking ? <Loader size={16} className="spin" aria-hidden /> : <Download size={16} aria-hidden />}{children}</a>
  )
}

/** Says what to watch, and never what comes out. */
function TryCard({ t, slow }: { t: TrySample; slow: boolean }) {
  const go = useNavigate()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const run = async () => {
    setBusy(true)
    setError(null)
    try {
      if (t.group === 'BATCH') go(`/?batch=${(await call<{ batch: string }>('/api/try-samples/batch', { method: 'POST' })).batch}`)
      else go(`/cases/${(await call<{ id: string }>(`/api/try-samples/${t.code}?stepMode=${slow}`, { method: 'POST' })).id}`)
    } catch (e) {
      setError((e as Error).message)
      setBusy(false)
    }
  }
  const word = busy ? 'Starting' : t.group === 'BATCH' ? 'Try the batch' : 'Try it'
  return (
    <article>
      <h3>{t.title}</h3>
      <p>{t.description}</p>
      {error && <p className="notice small" role="alert">{error}</p>}
      <footer><button onClick={run} disabled={busy} aria-label={`${word}: ${t.title}`}><Play size={16} aria-hidden />{word}</button>
        {t.group === 'EDGE' && t.files > 1 && <span className="soft small">{t.files} files</span>}</footer>
    </article>
  )
}

function SampleCard({ s, aiReady, slow }: { s: Sample; aiReady: boolean; slow: boolean }) {
  const go = useNavigate()
  const [n, setN] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const run = async () => {
    setBusy(true)
    try {
      const r = await call<{ id: string }>(`/api/samples/${s.id}/run?variant=${n}&stepMode=${slow}`, { method: 'POST' })
      go(`/cases/${r.id}`)
    } catch (e) {
      setError((e as Error).message)
      setBusy(false)
    }
  }
  return (
    <article>
      <h3>{s.title}</h3>
      <p>{s.description}</p>
      <p className="expect"><span className="soft">Expected</span><StatusBadge status={s.expected} owner={s.expectedOwner} /></p>
      {s.needsAi && !aiReady && <p className="soft small">AI reading is off, so this one will go to a person instead.</p>}
      <ErrorNote>{error}</ErrorNote>
      <footer>
        <button onClick={run} disabled={busy}><Play size={16} aria-hidden />{busy ? 'Starting' : 'Run'}</button>
        <a className="button" href={`/api/samples/${s.id}/pdf?variant=${n}`}><Download size={16} aria-hidden />PDF</a>
        <select value={n} onChange={(e) => setN(Number(e.target.value))} aria-label="Which made-up vendor">
          {Array.from({ length: s.variants }, (_, i) => <option key={i} value={i}>Vendor {i + 1}</option>)}
        </select>
      </footer>
    </article>
  )
}
