import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Download, Play } from 'lucide-react'
import { call, callAgain, useLoad, type AppStatus, type Sample, type TrySample } from '../api'
import { useChosen, type Mode } from '../chosen'
import { FileList } from '../FileList'
import { DropZone, ErrorNote, StatusBadge, folderOf, isAccepted, isTooLarge, pathOf, remember, remembered, sizeProblem } from '../ui'

interface Refused { fileName: string; reason: string }
const HINTS: Record<Mode, string> = {
  one: 'All files together are one vendor: registration form, GST certificate, PAN and cancelled cheque or bank letter. From another country: form, tax document and bank letter. Up to 10 MB each.',
  many: 'Files of different vendors, hundreds are fine. Papers that belong to the same vendor are put together. Up to 10 MB each.',
  folder: 'Every PDF, JPEG, PNG and Word file in it is taken, also from the folders inside. Each vendor gets a check and an email of their own.',
}
const MAX_BYTES = 45 * 1024 * 1024

/** Reads the file first. A file that the browser cannot open, or an empty one from a dropped folder, would stop the whole upload. */
const load = async (f: File) => {
  try {
    return new File([await f.arrayBuffer()], f.name, { type: f.type })
  } catch {
    return null
  }
}
const some = (files: File[]) => files.slice(0, 3).map(pathOf).join(', ') + (files.length > 3 ? ` and ${files.length - 3} more` : '')
const unreadable = (f: File) => `${pathOf(f)} cannot be opened on your computer. It may have been moved, or it is open in another program`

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
  const samples = useLoad<Sample[]>('/api/samples')
  const tries = useLoad<TrySample[]>('/api/try-samples')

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
    const tooLarge = bulk ? null : sizeProblem(files)
    setError(tooLarge)
    if (tooLarge) return
    setSent(0)
    try {
      if (!bulk) {
        const body = new FormData()
        for (const f of files) {
          const file = await load(f)
          if (!file) throw new Error(`${unreadable(f)}. Remove it from the list or choose it again.`)
          body.append('files', file)
        }
        body.set('deepRead', String(deep))
        body.set('stepMode', String(slow))
        const { id } = await call<{ id: string }>('/api/cases', { method: 'POST', body })
        setItems([])
        go(`/cases/${id}`)
        return
      }
      // Hundreds of files are sent in small groups. When all are there, the server sorts them by vendor.
      const batch = crypto.randomUUID()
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

  return (
    <>
      <header className="page"><div><h1>New submission</h1><p>Upload what a vendor sent you, or run a ready-made sample.</p></div>
        <label className="tick"><input type="checkbox" checked={slow} onChange={(e) => { setSlow(e.target.checked); remember('slow', e.target.checked ? 'yes' : 'no') }} />
          Pause briefly at each step so people can follow. The times shown stay real.</label></header>
      <section className="card pad">
        <div className="segments" role="group" aria-label="Kind of upload">
          <button aria-pressed={mode === 'one'} onClick={() => setMode('one')}>One vendor</button>
          <button aria-pressed={mode === 'many'} onClick={() => setMode('many')}>Many vendors (bulk)</button>
          <button aria-pressed={mode === 'folder'} onClick={() => setMode('folder')}>A whole folder</button>
        </div>
        <DropZone onFiles={add} hint={HINTS[mode]} folder={mode === 'folder'} />
        {files.length > 0 && (
          <>
            <FileList items={items} turn={turn} onChange={setItems} sent={bulk ? sent : sent === null ? null : 0} />
            <div className="row">
              {mode === 'one' && files.length > 4 && <p className="soft">If these files are from more than one vendor, each vendor gets a case of their own.</p>}
              {!bulk && status?.aiReady && (
                <label className="tick"><input type="checkbox" checked={deep} onChange={(e) => setDeep(e.target.checked)} />
                  Also look at every page with AI. This finds edited PDFs where the hidden text differs from what is printed.</label>)}
              <span className="grow" />
              <button className="primary" onClick={submit} disabled={sent !== null}>
                {sent !== null ? (waiting ? 'No answer, trying again' : bulk ? `Sending, ${sent} done` : 'Sending') : bulk ? `Process ${files.length} file${files.length > 1 ? 's' : ''}` : 'Process this vendor'}</button>
            </div>
          </>
        )}
        <ErrorNote>{error}</ErrorNote>
        {done && (
          <div className="notice">
            <p><b>{done.accepted} accepted, {done.refused.length} could not be used:</b></p>
            <ul>{done.refused.map((r) => <li key={r.reason}>{r.reason}</li>)}</ul>
            {done.accepted > 0 && <button className="primary" onClick={() => go(`/?batch=${done.batch}`)}>See the accepted ones</button>}
          </div>)}
      </section>

      <header className="page sub">
        <div><h2>Try a sample</h2><p>One click sends the papers of a made-up vendor through the same process as an upload. What the AI read comes from a saved result, so it is the same every time. Every check after that runs live.</p></div></header>
      <ErrorNote>{tries.error}</ErrorNote>
      <div className="samples">{tries.data?.filter((t) => t.group !== 'EDGE').map((t) => <TryCard key={t.code} t={t} slow={slow} />)}</div>
      <header className="page sub"><div><h3>Edge cases</h3><p>Thirteen awkward ones, each of a different kind and each with a vendor of its own.</p></div></header>
      <div className="samples">{tries.data?.filter((t) => t.group === 'EDGE').map((t) => <TryCard key={t.code} t={t} slow={slow} />)}</div>

      <header className="page sub">
        <div><h2>Samples with the expected result</h2><p>Made-up vendors, each showing one situation. They go through the same process as an upload.</p></div>
        <div className="row"><a className="button" href="/api/samples/pack.zip"><Download size={16} aria-hidden />Download these as 225 files</a>
          <a className="button primary" href="/api/samples/test-cases.zip"><Download size={16} aria-hidden />Download 410 test cases with a checklist</a>
          <a className="button primary" href="/api/samples/foreign-test-cases.zip"><Download size={16} aria-hidden />Download 58 foreign cases in 7 languages</a></div>
      </header>
      <ErrorNote>{samples.error}</ErrorNote>
      <div className="samples">{samples.data?.map((s) => <SampleCard key={s.id} s={s} aiReady={status?.aiReady ?? true} slow={slow} />)}</div>
    </>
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
  return (
    <article className="card sample">
      <h3>{t.group === 'NUMBERED' && <span className="code">{t.code.slice(-2)}</span>}{t.title}</h3>
      <p>{t.description}</p>
      {error && <p className="notice small" role="alert">{error}</p>}
      <footer><button className="primary" onClick={run} disabled={busy}><Play size={15} aria-hidden />{busy ? 'Starting' : 'Try it'}</button>
        {t.files > 1 && <span className="soft small">{t.files} files</span>}</footer>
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
    <article className="card sample">
      <h3>{s.title}</h3>
      <p>{s.description}</p>
      <p className="expect"><span className="soft">Expected</span><StatusBadge status={s.expected} owner={s.expectedOwner} /></p>
      {s.scanned && !aiReady && <p className="soft small">AI reading is off, so this one will go to a person instead.</p>}
      <ErrorNote>{error}</ErrorNote>
      <footer>
        <button className="primary" onClick={run} disabled={busy}><Play size={15} aria-hidden />Run</button>
        <a className="button" href={`/api/samples/${s.id}/pdf?variant=${n}`}><Download size={15} aria-hidden />PDF</a>
        <select value={n} onChange={(e) => setN(Number(e.target.value))} aria-label="Which made-up vendor">
          {Array.from({ length: s.variants }, (_, i) => <option key={i} value={i}>Vendor {i + 1}</option>)}
        </select>
      </footer>
    </article>
  )
}
