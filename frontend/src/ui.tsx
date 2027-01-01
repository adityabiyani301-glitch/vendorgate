import { useEffect, useId, useRef, useState, type ComponentProps, type ReactNode } from 'react'
import { AlertTriangle, BellRing, Check, CircleX, Clock3, FolderOpen, Loader, Mail, MailCheck, MailX, Moon, ShieldAlert, ShieldCheck, Sun, UploadCloud, UserRoundSearch, X } from 'lucide-react'
import { callAgain, newId, PAUSES, post, since, when, type Email, type Flagged, type Owner, type Status, type Waiting } from './api'

/** The logo from the brand folder. The version with the white letters is only for the dark mode, and the style sheet shows the one that fits. */
export function Logo() {
  return (
    <>
      <img className="logo for-light" src="/brand/sentinel-logo.svg" width={220} height={64} alt="Sentinel Vendor Onboarding" />
      <img className="logo for-dark" src="/brand/sentinel-logo-dark.svg" width={220} height={64} alt="Sentinel Vendor Onboarding" />
    </>
  )
}

/** Switches between the light and the dark mode. The choice is kept in this browser, and public/theme.js reads it before the page is drawn. */
export function ThemeButton() {
  const other = () => {
    const root = document.documentElement, next = root.dataset.theme === 'dark' ? 'light' : 'dark'
    root.dataset.theme = next
    remember('theme', next)
  }
  return (
    <button type="button" className="theme" onClick={other}>
      <Moon size={18} className="for-light" aria-hidden /><Sun size={18} className="for-dark" aria-hidden />
      <span>Light or dark<span className="hidden for-light">, light is on</span><span className="hidden for-dark">, dark is on</span></span>
    </button>
  )
}

const look = (status: Status, owner?: Owner) =>
  status === 'APPROVED' ? (['ok', Check, 'Approved'] as const)
  : status === 'REJECTED' ? (['bad', CircleX, 'Rejected'] as const)
  : status === 'FAILED' ? (['bad', AlertTriangle, 'Stopped with an error'] as const)
  : status === 'PROCESSING' ? (['run', Loader, 'Processing'] as const)
  : owner === 'REVIEWER' ? (['person', UserRoundSearch, 'Needs a person'] as const)
  : (['vendor', Clock3, 'Waiting for vendor'] as const)

/** The sign of a status in its colour, for places that say the word themselves. */
export function StatusIcon({ status, owner, size = 15 }: { status: Status; owner?: Owner; size?: number }) {
  const [cls, Icon] = look(status, owner)
  return <Icon size={size} className={cls} aria-hidden />
}

export function StatusBadge({ status, owner }: { status: Status; owner?: Owner }) {
  const [cls, Icon, label] = look(status, owner)
  return <span className={`badge ${cls}`}><Icon size={15} className={status === 'PROCESSING' ? 'spin' : ''} aria-hidden />{label}</span>
}

/** Beside the status of a case that is like a vendor on the fraud list. */
export function FraudBadge({ c }: { c: Flagged }) {
  if (!c.fraud) return null
  const cleared = c.fraud === 'CLEARED', Icon = cleared ? ShieldCheck : ShieldAlert
  return <span className={`badge ${cleared ? 'note' : 'fraud'}`}><Icon size={14} aria-hidden />{c.fraud === 'LISTED' ? `On the fraud list: ${c.fraudCode}` : cleared ? `Compared with ${c.fraudCode}: somebody else` : `Like ${c.fraudCode} on the fraud list`}</span>
}

export function ErrorNote({ children }: { children: ReactNode }) {
  return children ? <p className="error" role="alert"><AlertTriangle size={16} aria-hidden />{children}</p> : null
}

/** It shows up after half a second. So nothing flickers while the server is fast. */
export function Wait({ children }: { children: ReactNode }) {
  return <p className="loading"><Loader className="spin" aria-hidden />{children}</p>
}

/** The browsers of phones and tablets show only the first page of a PDF that is inside a page, or nothing at all. */
export const SHOWS_PDF = navigator.pdfViewerEnabled !== false && !matchMedia('(pointer: coarse)').matches

/** A picture from the server. An <img> does not say why it stays empty, and a server that is asleep or busy is worth another try. */
export function SafePicture({ src, onGone, ...rest }: { src: string; onGone?: () => void } & ComponentProps<'img'>) {
  const [turn, setTurn] = useState(0)
  const failed = async () => {
    const status = await fetch(src, { method: 'HEAD' }).then((r) => r.status, () => 0)
    if (turn === PAUSES.length || (status >= 400 && status < 500)) onGone?.()
    else setTimeout(() => setTurn(turn + 1), PAUSES[turn] * 1000)
  }
  return <img key={turn} {...rest} src={src} onError={failed} />
}

export function Dialog({ title, onClose, wide = false, children }: { title: string; onClose: () => void; wide?: boolean; children: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null)
  const id = useId()
  useEffect(() => { ref.current?.showModal() }, [])
  return (
    <dialog ref={ref} className={wide ? 'wide' : ''} aria-labelledby={id} onClose={onClose}>
      <header><h2 id={id}>{title}</h2>
        <button className="icon" onClick={() => ref.current?.close()} aria-label="Close"><X size={18} /></button></header>
      {children}
    </dialog>
  )
}

/** What can be uploaded. The server looks at the content as well, because a name can be wrong. */
export const isAccepted = (f: File) => /\.(pdf|jpe?g|png|docx)$/i.test(f.name)
export const ACCEPT = '.pdf,.jpg,.jpeg,.png,.docx'

/** Where a file was inside the folder that was chosen: "" for the folder itself. */
const folders = new WeakMap<File, string>()
/** Null for a file that was chosen on its own. */
export const folderOf = (f: File) => folders.get(f) ?? null
export const pathOf = (f: File) => (folderOf(f) ? `${folderOf(f)}/${f.name}` : f.name)
/** For a file that takes the place of another one. */
export const keepFolder = (from: File, to: File) => { const where = folders.get(from); if (where !== undefined) folders.set(to, where) }

const MB = 1024 * 1024
/** The same limits as on the server. Without them, a large file is sent for minutes before it is refused. */
export const isTooLarge = (f: File) => f.size > 10 * MB
/** For files that are sent in one go. */
export function sizeProblem(files: File[]): string | null {
  const large = files.find(isTooLarge)
  if (large) return `${pathOf(large)} has ${Math.ceil(large.size / MB)} MB. Each file can be up to 10 MB.`
  return files.reduce((n, f) => n + f.size, 0) > 58 * MB ? 'These files are too large to be sent in one go. Together they can have up to 58 MB.' : null
}

/** So many files in a row that could not be read at all. */
let lost = 0
/** What is in a file. Safari sometimes says that a file is not there although it is, and the next try works. Twelve tries take less than a second. */
export async function contentOf(f: Blob): Promise<ArrayBuffer> {
  for (let n = 1; ; n++) {
    try {
      const content = await f.arrayBuffer()
      lost = 0
      return content
    } catch (e) {
      // After three that are really gone, the whole folder was probably moved, and nobody should wait long for the others.
      if (n >= (lost < 3 ? 12 : 4)) {
        lost++
        throw e
      }
      await new Promise((r) => setTimeout(r, 10 * n))
    }
  }
}

/** Reads the file first. A file that the browser cannot open, or an empty one from a dropped folder, would stop the whole upload. */
export const load = async (f: File) => {
  try {
    return new File([await contentOf(f)], f.name, { type: f.type })
  } catch {
    return null
  }
}
export const unreadable = (f: File) => `${pathOf(f)} cannot be opened on your computer. It may have been moved, or it is open in another program`

/** All files in one request. Without a look at them first, a file that has been moved meanwhile seems to be a server that does not answer. */
export async function inOneGo(files: File[], what = 'Please choose it again.') {
  const tooLarge = sizeProblem(files)
  if (tooLarge) throw new Error(tooLarge)
  const body = new FormData()
  for (const f of files) {
    const file = await load(f)
    if (!file) throw new Error(`${unreadable(f)}. ${what}`)
    body.append('files', file)
  }
  return body
}

/** More files for a case that is there already. */
export async function sendMore(url: string, files: File[], onWait: (waiting: boolean) => void) {
  const body = await inOneGo(files)
  body.set('run', newId())
  await callAgain(url, { method: 'POST', body }, onWait)
}

/** Files that the computer puts into folders by itself. */
const isOwnFile = (f: File) => !/^(\.|~\$|thumbs\.db$|desktop\.ini$)/i.test(f.name)

/** Everything inside a dropped folder, also in the folders inside it. */
async function filesIn(entry: FileSystemEntry): Promise<[File, string][]> {
  if (entry.isFile) return [[await new Promise<File>((ok, no) => (entry as FileSystemFileEntry).file(ok, no)), entry.fullPath]]
  const reader = (entry as FileSystemDirectoryEntry).createReader(), out: [File, string][] = []
  // The browser hands over at most 100 at a time.
  for (;;) {
    const some = await new Promise<FileSystemEntry[]>((ok, no) => reader.readEntries(ok, no))
    if (some.length === 0) return out
    for (const e of some) out.push(...(await filesIn(e)))
  }
}

export function DropZone({ onFiles, hint, folder = false }: { onFiles: (f: File[]) => void; hint?: string; folder?: boolean }) {
  const [over, setOver] = useState(false)
  const input = useRef<HTMLInputElement>(null)
  const take = (list: FileList | null) => {
    const files = [...(list ?? [])]
    files.forEach((f) => { if (f.webkitRelativePath) folders.set(f, f.webkitRelativePath.split('/').slice(1, -1).join('/')) })
    const own = files.filter((f) => !f.webkitRelativePath || isOwnFile(f))
    if (own.length) onFiles(own)
    if (input.current) input.current.value = ''
  }
  const drop = async (data: DataTransfer) => {
    const entries = [...data.items].map((i) => i.webkitGetAsEntry()).filter((e) => e !== null)
    const dirs = entries.filter((e) => e.isDirectory)
    if (dirs.length === 0) return take(data.files)
    const all = (await Promise.all(entries.map(filesIn))).flat()
    // With one folder, the paths start inside it. With several, each of them counts as a folder inside.
    all.forEach(([f, path]) => folders.set(f, path.split('/').slice(entries.length === 1 ? 2 : 1, -1).join('/')))
    onFiles(all.map(([f]) => f).filter(isOwnFile))
  }
  return (
    <label className={`drop ${over ? 'over' : ''}`}
      onDragOver={(e) => { e.preventDefault(); setOver(true) }}
      onDragLeave={() => setOver(false)}
      onDrop={(e) => { e.preventDefault(); setOver(false); void drop(e.dataTransfer) }}>
      {folder ? <FolderOpen size={28} aria-hidden /> : <UploadCloud size={28} aria-hidden />}
      <strong>{folder ? 'Drop a folder here, or click to choose one' : 'Drop files here, or click to choose'}</strong>
      <span>PDF, JPEG, PNG or Word (.docx), up to 10 MB each</span>
      {hint && <span>{hint}</span>}
      <input key={String(folder)} ref={input} type="file" multiple onChange={(e) => take(e.target.files)}
        {...(folder ? { webkitdirectory: '' } : { accept: ACCEPT })} />
    </label>
  )
}

/**
 * An email as the vendor sees it, with the icon on top. The link to a vendor's own page opens on this website, whatever
 * address the email was written with. Any other address stays plain text, because it can come from a paper that somebody sent in.
 */
export function EmailBody({ text }: { text: string }) {
  return (
    <div className="letter"><img src="/brand/sentinel-icon.png" width={44} height={44} alt="Sentinel" />
      <pre>{text.split(/(https?:\/\/\S+)/).map((part, i) => {
        const own = i % 2 ? part.match(/^https?:\/\/[^/]+(\/respond\/[0-9a-f]+)/)?.[1] : null
        return own ? <a key={i} href={own}>{part}</a> : part
      })}</pre></div>
  )
}

/** A subject ends with the number of its case. That stays in one piece when the line is full. */
export function Subject({ text }: { text: string }) {
  const at = text.lastIndexOf(' (VO-')
  return at < 0 ? <>{text}</> : <>{text.slice(0, at + 1)}<span className="nowrap">{text.slice(at + 1)}</span></>
}

type Look = [cls: string, icon: typeof Check, word: string]

/** Did the email reach the made-up vendor? */
export function vendorMail(m: Email): Look {
  return !m.to ? ['person', MailX, 'No address'] : m.detail?.includes('synthetic mailbox') ? ['ok', Check, 'Delivered'] : ['note', Mail, 'Not a made-up address']
}

/** Did the copy reach your own inbox? */
export function copyWord(m: Email): Look {
  return m.copyStatus === 'SENT' ? ['ok', MailCheck, 'Sent'] : m.copyStatus === 'FAILED' ? ['bad', MailX, 'Not sent']
    : m.copyStatus === 'WAITING' ? (m.copyProblem ? ['person', Clock3, 'Tried again later'] : ['run', Clock3, 'On its way']) : ['note', Mail, 'No copy']
}

export function CopyNote({ m }: { m: Email }) {
  const [cls, Icon] = copyWord(m), inbox = m.copyTo ?? 'your inbox'
  return (
    <p className={`copy small ${cls}`}><Icon size={15} aria-hidden />{m.copyStatus === 'SENT' ? `A no-reply copy was sent to ${inbox}${m.copySentAt ? `, ${when(m.copySentAt)}` : ''}.`
      : m.copyStatus === 'FAILED' ? `The copy to ${inbox} was not sent. ${m.copyProblem ?? ''}`
      : m.copyStatus === 'WAITING' ? (m.copyProblem ? `The copy to ${inbox} has not gone out yet. ${m.copyProblem}. ${m.copyNext ? `Next try ${when(m.copyNext)}.` : ''}` : `A no-reply copy to ${inbox} is on its way.`)
      : 'No copy was sent to a real inbox.'}</p>
  )
}

/** How long the vendor has kept us waiting, and which reminders went out in that time. Brief when the page says that anyway. */
export function WaitingFor({ c, brief }: { c: Waiting; brief?: boolean }) {
  if (!c.waitingSince) return null
  return (
    <span className="waiting" title={`Asked ${when(c.waitingSince)}`}>Waiting {since(c.waitingSince)}
      {!brief && c.remindersSent! > 0 && <small>{c.remindersArrived ? `${c.remindersSent} reminder${c.remindersSent === 1 ? '' : 's'}, the last ${when(c.remindedAt!)}` : 'No email can reach this vendor'}</small>}</span>)
}

/** Sends the usual reminder with the link for sending files. After that it rests for a minute, as the server does. */
export function RemindButton({ c: { id, remindedAt, remindersArrived }, onSent }: { c: Waiting & { id: string }; onSent: () => void }) {
  const [name] = useReviewer()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const left = remindedAt ? 60_000 - (Date.now() - new Date(remindedAt).getTime()) : 0
  const [, wake] = useState(0)
  useEffect(() => {
    if (left <= 0) return
    const t = setTimeout(() => wake((n) => n + 1), left + 200)
    return () => clearTimeout(t)
  }, [remindedAt])
  const send = async () => {
    setBusy(true)
    setError(null)
    try { await post(`/api/cases/${id}/reminder`, { reviewer: name || 'Reviewer' }) } catch (e) { setError((e as Error).message) }
    setBusy(false)
    onSent()
  }
  return (
    <span className="remind">
      <button disabled={busy || left > 0} onClick={(e) => { e.stopPropagation(); send() }}><BellRing size={15} aria-hidden />{busy ? 'Sending' : left <= 0 ? 'Send reminder' : remindersArrived ? 'Reminder sent' : 'Not sent'}</button>
      {error && <small role="alert">{error}</small>}
    </span>)
}

/** What this browser remembers. Some browsers are set to remember nothing, and then even asking is an error. */
export const remembered = (key: string) => { try { return localStorage.getItem(key) } catch { return null } }
export const remember = (key: string, value: string) => { try { localStorage.setItem(key, value) } catch { /* then it is typed in again next time */ } }

/** Remembers the reviewer's name on this computer. */
export function useReviewer(): [string, (s: string) => void] {
  const [name, set] = useState(() => remembered('reviewer') ?? '')
  return [name, (s) => { set(s); remember('reviewer', s) }]
}
