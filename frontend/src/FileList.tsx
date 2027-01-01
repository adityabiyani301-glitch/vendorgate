import { useEffect, useRef, useState } from 'react'
import { Check, ChevronDown, ChevronLeft, ChevronRight, Eye, FileImage, FileText, FileType, Loader, Pencil, Replace, Search, Trash2 } from 'lucide-react'
import type { Chosen } from './chosen'
import { ACCEPT, contentOf, Dialog, ErrorNote, isAccepted, isTooLarge, keepFolder, pathOf, SHOWS_PDF, sizeProblem, Wait } from './ui'

const size = (bytes: number) => (bytes < 1024 * 1024 ? `${Math.ceil(bytes / 1024)} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`)
const ending = (name: string) => name.match(/\.[^.]+$/)?.[0] ?? ''
const kind = (f: File) => (/\.pdf$/i.test(f.name) ? 'PDF' : /\.docx$/i.test(f.name) ? 'Word' : 'Picture')
const ICON = { PDF: FileText, Word: FileType, Picture: FileImage }
const MANY = 10

/** Every file of an upload that has not been sent yet: look at it, rename it, swap it for another one or take it out. */
export function FileList({ items, turn, onChange, sent }: { items: Chosen[]; turn: number; onChange: (items: Chosen[]) => void; sent: number | null }) {
  const [open, setOpen] = useState(true)
  const [q, setQ] = useState('')
  const [picked, setPicked] = useState<Set<number>>(new Set())
  const [viewing, setViewing] = useState<number | null>(null)
  const [renaming, setRenaming] = useState<number | null>(null)
  const [error, setError] = useState<string | null>(null)
  const swap = useRef<{ id: number; input: HTMLInputElement | null }>({ id: 0, input: null })
  const locked = sent !== null
  const shown = items.filter((i) => pathOf(i.file).toLowerCase().includes(q.trim().toLowerCase()))
  const chosen = items.filter((i) => picked.has(i.id))
  const allPicked = shown.length > 0 && shown.every((i) => picked.has(i.id))

  const remove = (ids: Set<number>) => {
    setError(null)
    onChange(items.filter((i) => !ids.has(i.id)))
    setPicked(new Set([...picked].filter((id) => !ids.has(id))))
  }
  /** Returns false when another file is already called that. */
  const put = (id: number, file: File) => {
    if (items.some((i) => i.id !== id && pathOf(i.file).toLowerCase() === pathOf(file).toLowerCase())) {
      setError(`There is already a file called ${pathOf(file)} in the list.`)
      return false
    }
    setError(null)
    onChange(items.map((i) => (i.id === id ? { ...i, file } : i)))
    return true
  }
  const rename = (item: Chosen, name: string) => {
    const base = name.trim().replace(/[\\/:*?"<>|]/g, '_')
    if (!base) return setRenaming(null)
    const next = new File([item.file], base + ending(item.file.name), { type: item.file.type, lastModified: item.file.lastModified })
    keepFolder(item.file, next)
    if (put(item.id, next)) setRenaming(null)
  }
  const replace = (file: File | undefined) => {
    const old = items.find((i) => i.id === swap.current.id)
    if (swap.current.input) swap.current.input.value = ''
    if (!file || !old) return
    if (!isAccepted(file)) return setError(`${file.name} cannot be used. Only PDF, JPEG, PNG and Word (.docx) files can be read.`)
    if (isTooLarge(file)) return setError(sizeProblem([file]))
    keepFolder(old.file, file)
    put(old.id, file)
  }

  return (
    <section className="chosen" aria-label="Files of this upload">
      <header>
        <button className="fold" aria-expanded={open} onClick={() => setOpen(!open)}>
          <ChevronDown size={18} aria-hidden />{items.length} file{items.length === 1 ? '' : 's'}<span className="soft">{size(items.reduce((n, i) => n + i.file.size, 0))}</span></button>
        {open && items.length > MANY && <label className="search"><Search size={15} aria-hidden /><input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Find a file" aria-label="Find a file" /></label>}
        <span className="grow" />
        {chosen.length > 0 && <button className="danger" disabled={locked} onClick={() => remove(picked)}><Trash2 size={15} aria-hidden />Remove {chosen.length} selected</button>}
        <button disabled={locked} onClick={() => remove(new Set(items.map((i) => i.id)))}>Remove all</button>
      </header>
      <ErrorNote>{error}</ErrorNote>
      {open && (
        <div className="scroller">
          <table>
            <thead><tr><th><input type="checkbox" aria-label="Select all" checked={allPicked} disabled={locked}
              onChange={() => setPicked(allPicked ? new Set() : new Set(shown.map((i) => i.id)))} /></th><th>File</th><th>Kind</th><th>Size</th><th><span className="hidden">What to do</span></th></tr></thead>
            <tbody>
              {shown.map((i) => {
                const Icon = ICON[kind(i.file)], place = pathOf(i.file).slice(0, -i.file.name.length)
                const state = sent === null ? null : items.indexOf(i) < sent ? 'done' : 'next'
                return (
                  <tr key={i.id} className={picked.has(i.id) ? 'picked' : ''}>
                    <td><input type="checkbox" aria-label={`Select ${i.file.name}`} checked={picked.has(i.id)} disabled={locked}
                      onChange={() => setPicked((old) => { const n = new Set(old); if (!n.delete(i.id)) n.add(i.id); return n })} /></td>
                    <td className="name">{renaming === i.id ? (
                      <form onSubmit={(e) => { e.preventDefault(); rename(i, new FormData(e.currentTarget).get('name') as string) }}>
                        <input name="name" autoFocus defaultValue={i.file.name.slice(0, i.file.name.length - ending(i.file.name).length)} aria-label="New name"
                          onFocus={(e) => e.target.select()} onKeyDown={(e) => { if (e.key === 'Escape') { setRenaming(null); setError(null) } }} />{ending(i.file.name)}
                        <span><button className="primary">Save</button><button type="button" onClick={() => { setRenaming(null); setError(null) }}>Cancel</button></span></form>
                    ) : (
                      <button className="text" onClick={() => setViewing(i.id)}><Icon size={16} aria-hidden /><span>{place && <span className="soft">{place}</span>}{i.file.name}</span></button>)}
                      {turn > 1 && i.turn === turn && <span className="new">Just added</span>}</td>
                    <td>{kind(i.file)}</td><td className="nowrap">{size(i.file.size)}</td>
                    <td className="tools">{state === 'done' ? <span className="ok"><Check size={15} aria-hidden />Sent</span> : state === 'next' ? <span className="soft"><Loader size={15} aria-hidden />Waiting</span> : (
                      <>
                        <button className="icon" title="Look at it" aria-label={`Look at ${i.file.name}`} onClick={() => setViewing(i.id)}><Eye size={17} /></button>
                        <button className="icon" title="Rename" aria-label={`Rename ${i.file.name}`} onClick={() => { setError(null); setRenaming(i.id) }}><Pencil size={16} /></button>
                        <button className="icon" title="Swap for another file" aria-label={`Swap ${i.file.name} for another file`} onClick={() => { swap.current.id = i.id; swap.current.input?.click() }}><Replace size={16} /></button>
                        <button className="icon delete" title="Remove" aria-label={`Remove ${i.file.name}`} onClick={() => remove(new Set([i.id]))}><Trash2 size={16} /></button>
                      </>)}</td>
                  </tr>)
              })}
              {shown.length === 0 && <tr><td colSpan={5} className="soft">No file has this name.</td></tr>}
            </tbody>
          </table>
        </div>)}
      <input ref={(e) => { swap.current.input = e }} type="file" accept={ACCEPT} hidden onChange={(e) => replace(e.target.files?.[0])} />
      {viewing !== null && items.length > 0 && <Viewer items={items} id={viewing} onGo={setViewing} onClose={() => setViewing(null)} onRemove={(id) => remove(new Set([id]))} />}
    </section>
  )
}

/** One file at full size, with the way to the next one. */
function Viewer({ items, id, onGo, onClose, onRemove }: { items: Chosen[]; id: number; onGo: (id: number | null) => void; onClose: () => void; onRemove: (id: number) => void }) {
  const at = items.findIndex((i) => i.id === id), item = items[at] as Chosen | undefined
  const [url, setUrl] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const file = item?.file

  useEffect(() => {
    if (!file) return
    let made: string | null = null, stopped = false
    setUrl(null)
    setError(null)
    const show = async () => {
      try {
        let blob: Blob = file
        if (kind(file) === 'Word') {
          // The browser cannot show Word files, so the server makes the same PDF from it that will be checked.
          const body = new FormData()
          body.append('file', file)
          const r = await fetch('/api/preview', { method: 'POST', body })
          if (!r.ok) throw new Error(((await r.json().catch(() => null)) as { message?: string } | null)?.message ?? 'This Word file cannot be shown.')
          blob = await r.blob()
        } else {
          // Fails when the file was moved or deleted after it was chosen.
          await contentOf(file.slice(0, 1))
          if (kind(file) === 'PDF' && file.type !== 'application/pdf') blob = new Blob([file], { type: 'application/pdf' })
        }
        if (stopped) return
        made = URL.createObjectURL(blob)
        setUrl(made)
      } catch (e) {
        if (!stopped) setError(e instanceof DOMException ? 'This file cannot be opened any more. It may have been moved or deleted on your computer.' : (e as Error).message)
      }
    }
    void show()
    return () => { stopped = true; if (made) URL.revokeObjectURL(made) }
  }, [file])

  if (!item || !file) return null
  const next = items[at + 1] ?? items[at - 1]
  return (
    <Dialog title={file.name} onClose={onClose} wide>
      <div className="row">
        <button disabled={at === 0} onClick={() => onGo(items[at - 1].id)}><ChevronLeft size={16} aria-hidden />Previous</button>
        <span className="soft">{at + 1} of {items.length}</span>
        <button disabled={at === items.length - 1} onClick={() => onGo(items[at + 1].id)}>Next<ChevronRight size={16} aria-hidden /></button>
        <span className="grow" />
        <button className="danger" onClick={() => { onGo(next?.id ?? null); onRemove(item.id) }}><Trash2 size={15} aria-hidden />Remove this file</button>
      </div>
      <ErrorNote>{error}</ErrorNote>
      <div className="look">{!url && !error && <Wait>Opening the file</Wait>}
        {url && (kind(file) === 'Picture' ? <img src={url} alt={file.name} onError={() => setError('This picture is damaged and cannot be shown.')} />
          : SHOWS_PDF ? <iframe key={url} src={`${url}#navpanes=0&view=FitH`} title={file.name} />
          : <div className="empty"><p>This browser shows PDF files only on a page of their own.</p><a className="button" href={url} target="_blank">Open the file</a></div>)}</div>
    </Dialog>
  )
}
