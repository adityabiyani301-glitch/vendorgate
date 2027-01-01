import { useCallback, useEffect, useRef, useState } from 'react'

export type Status = 'PROCESSING' | 'APPROVED' | 'PENDING' | 'REJECTED' | 'FAILED'
export type Owner = 'VENDOR' | 'REVIEWER' | null
export type Outcome = 'PASS' | 'NOTE' | 'VENDOR_ACTION' | 'REVIEW' | 'REJECT'
export type StageStatus = 'WAITING' | 'RUNNING' | 'PASSED' | 'ATTENTION' | 'FAILED' | 'SKIPPED'

export interface CaseRow extends Waiting, Flagged {
  id: string; ref: string; vendorName: string | null; status: Status; owner: Owner; summary: string | null
  batchId: string | null; round: number; decidedBy: string | null; createdAt: string; seconds: number | null; fileName: string | null
  sample: string | null; updatedAt: string; like: Mention | null
}
/** Another case or vendor that shares something with this one, as a check has found. A vendor who was there from the beginning has no case. */
export interface Mention { shared: string; code: string; name: string | null; caseId: string | null }
/** The same with all details of both next to each other. */
export interface Alike {
  code: string; vendorCode: string | null; caseId: string | null; name: string | null; ref: string | null; status: Status | null; owner: Owner; createdAt: string | null
  rows: Evidence[]; shared: string[]; checks: string[]
}
/** Only while a case waits for the vendor. Otherwise all of them are null. Reminders do not arrive when no email can reach the vendor. */
export interface Waiting { waitingSince: string | null; remindersSent: number | null; remindedAt: string | null; remindersArrived: boolean | null }
/** LISTED: it is a vendor on the fraud list. SIMILAR: it is like one. CLEARED: a person compared the two, and it is somebody else. */
export interface Flagged { fraud: 'LISTED' | 'SIMILAR' | 'CLEARED' | null; fraudCode: string | null }
/** One line of a finding. The last three are only there when it compares a detail with a vendor on the fraud list. */
export interface Evidence { source: string; value?: string; listed?: string; match?: 'SAME' | 'ALMOST' | 'COMMON' | 'DIFFERENT'; note?: string }
export interface Finding {
  code: string; group: string; outcome: Outcome; title: string; explanation: string
  evidence: Evidence[]; vendorMessage: string | null
}
export interface Stage { code: string; title: string; status: StageStatus; summary: string | null; startedAt: string | null; finishedAt: string | null }
export interface DocRead { type: string; fileName: string; page: number; legibility: string; note: string | null; readBy: string }
export interface Run {
  id: string; round: number; trigger: string; actor: string; status: string; error: string | null
  queuedAt: string; startedAt: string | null; finishedAt: string | null
  findings: Finding[]; stages: Stage[]; read: { docs: DocRead[]; notes: string[]; unreadPages: string[]; method: string } | null
}
export interface CompareRow {
  field: string; label: string; form: string | null; corrected: boolean; onFile: string | null; changed: boolean
  /** Blank on the form, but another document shows it. */
  taken: { value: string; label: string } | null
  documents: { type: string; label: string; value: string; match: 'SAME' | 'CLOSE' | 'DIFFERENT' | 'OTHER_SCRIPT' | 'NONE'; corrected: boolean }[]
}
export type OriginalState = 'SAME' | 'DIFFERENT' | 'MISSING' | 'NOT_RECORDED' | 'OPTIONAL' | 'UNCLEAR'
/** A signature or stamp cut out of the form, next to the one in the database. Pictures are data URLs. */
export interface MarkPair { label: string; state: OriginalState; form: string | null; original: string | null; likeness: number; needed: number }
/** Something that the Case Investigator has seen, for example a page or another case. Not everything has a place to look at. */
export interface Source { id: string; kind: 'CHECK' | 'PAGE' | 'VENDOR' | 'RECORD' | 'REGISTER' | 'FRAUD' | 'CASE'; label: string; link: string | null }
/** One look of the Case Investigator at a case. The report is only there when it has come to an end with one. */
export interface Investigation {
  id: string; status: 'QUEUED' | 'RUNNING' | 'DONE' | 'PARTIAL' | 'FAILED'; startedBy: string; model: string | null
  steps: { number: number; tool: string; title: string; reason: string | null; result: string; sources: string[]; millis: number; ok: boolean }[]
  sources: Source[]
  report: {
    summary: string | null; findings: { kind: 'MATCHES' | 'DOES_NOT_MATCH' | 'UNCLEAR'; text: string; sources: string[] }[]; nextStep: string | null; vendorQuestion: string | null
    /** Why the question for the vendor is missing. */
    leftOut: 'TOO_MUCH' | 'NUMBER' | null
  } | null
  /** Points that no source supported. */
  removed: number
  aiCalls: number; problem: string | null; createdAt: string; startedAt: string | null; finishedAt: string | null
  /** False when the case was checked again since then. */
  newest: boolean
}
/** The answer of the "Fetch original details" button. */
export interface Original {
  found: boolean; fetchedAt: string; table?: string; matchedBy?: string; code?: string; legalName?: string
  fields?: Record<string, { value: string | null; state: OriginalState }>
  marks?: MarkPair[]
}
export interface Email {
  id: string; kind: string; to: string | null; subject: string; body: string; status: string; detail: string | null; createdAt: string
  /** The copy to your own inbox. Null when none was asked for. */
  copyStatus: 'WAITING' | 'SENT' | 'FAILED' | null; copyTo: string | null; copySentAt: string | null; copyNext: string | null; copyProblem: string | null
}
export interface CaseDetail extends Waiting, Flagged {
  id: string; ref: string; vendorName: string | null; status: Status; owner: Owner; summary: string | null; decidedBy: string | null
  round: number; batchId: string | null; sample: string | null; sampleVariant: number | null; createdAt: string
  runs: Run[]; comparison: CompareRow[]; missingDocuments: string[]; foreign: boolean
  /** There is a form, but nobody can read it. */
  blurredForm: boolean
  reminders: { sent: number; max: number; reached: boolean; nextAt: string } | null; vendorSeenAt: string | null
  onFile: { vendorCode: string; legalName: string; phone: string } | null
  files: { id: string; round: number; fileName: string; size: number; pages: number; uploadedAt: string; originalKind: 'JPEG' | 'PNG' | 'WORD' | null }[]
  emails: Email[]
  audit: { id: number; at: string; actor: string; action: string; detail: string | null }[]
}
export interface Stats {
  total: number; approved: number; rejected: number; waitingVendor: number; waitingReviewer: number; processing: number; fraud: number
  sorting: { files: number; read: number }
  handledAutomatically: number; medianSeconds: number | null; reasons: { title: string; count: number }[]
}
/** What is known about one detail on a page. */
export type BoxState = 'FRAUD' | 'WRONG' | 'MISSING' | 'CHECK' | 'RIGHT' | 'READ' | 'TAKEN' | 'BLANK'
export interface SheetBox {
  key: string; field: string | null; label: string
  /** The label as it is on the page, and in English if that is another language. */
  printed: string | null; english: string | null
  value: string | null; state: BoxState; notes: string[]; whose: string | null
  page: number | null
  /** Top, left, bottom and right, as parts of the page from 0 to 1. */
  box: [number, number, number, number] | null
  /** True when something else follows right after it, so its number has to stand before it. */
  numberBefore: boolean
}
export interface SheetDoc {
  key: string; type: string; title: string; used: boolean; missing: boolean; fileId: string | null; fileName: string | null
  /** Nobody can read it. */
  blurred: boolean
  firstPage: number; lastPage: number; readBy: string | null; boxes: SheetBox[]
}
export interface Sheet {
  ready: boolean; aiReady: boolean; files: { id: string; fileName: string; pages: number }[]
  /** Which boxes a check is about. */
  findings?: { code: string; title: string; keys: string[] }[]
  docs?: SheetDoc[]; counts?: Partial<Record<BoxState, number>>; unread?: string[]; short?: string[]
}
/** A folder or many files: first all files are read, then every vendor gets a case. */
export interface UploadState { status: 'RECEIVING' | 'SORTING' | 'DONE' | 'FAILED'; files: number; read: number; vendors: number }
export interface AppStatus {
  /** aiResting: it is set up, but the free server may not send more pictures to it before tomorrow. Then aiReady is false. */
  reminderMinutes: number; aiReady: boolean; aiResting: boolean; aiModel: string; aiUsedToday: number; aiDailyLimit: number; emailReady: boolean; resetNeedsPin: boolean; maxFiles: number
  /** The usual database is away, and this one may not have every case. */
  onReserve: boolean
  /** The address of a second copy of this website with the same cases, or an empty text. */
  otherHome: string
}
export interface Sample {
  id: string; title: string; description: string; expected: Status; expectedOwner: Owner; needsAi: boolean; variants: number
}
/** One button under "Try a sample". The result is not in here, so it cannot be shown by mistake. */
export interface TrySample { code: string; group: 'NUMBERED' | 'BATCH' | 'EDGE'; title: string; description: string; files: number }
export interface MailMessage extends Email { from: string; caseId: string; ref: string; vendorName: string | null; bulk: boolean }
export interface InboxState { address: string | null; sent: number; sentToday: number; waiting: number; missing: number; nextTry: string | null; problem: string | null }
/** The address "none" stands for the emails to vendors whose address nobody knows. */
export interface Mailboxes {
  total: number; inbox: InboxState
  boxes: { address: string; count: number; latestAt: string; latestSubject: string; vendorName: string | null }[]
}
/** The papers in a file that was chosen but not sent yet. Unsure pages can only be read by AI. */
export interface Recognised { papers: { type: string; page: number }[]; unsure: number }
export interface VendorRow {
  id: number; vendorCode: string; legalName: string; tradeName: string | null; entityType: string | null; pan: string | null; gstin: string | null; state: string | null
  country: string | null; taxNumber: string | null; bankCode: string | null
  email: string; phone: string; bankName: string | null; accountNumber: string; ifsc: string | null; onboardedAt: string; caseId: string | null; changes: number
}

/** A vendor who cheated somebody or did not pay. Everything but the name can be missing. */
export interface FraudRow {
  code: string; kind: 'FRAUD' | 'DEFAULTER'; reason: string | null; since: string; legalName: string; tradeName: string | null; entityType: string | null
  pan: string | null; gstin: string | null; state: string | null; address: string | null; contactName: string | null; email: string | null; phone: string | null
  bankName: string | null; accountHolder: string | null; accountNumber: string | null; ifsc: string | null
  country: string | null; taxNumber: string | null; bankCode: string | null; signed: boolean
  /** How many submissions were flagged because of it. */
  cases: number
}

/** What went wrong, in words for the screen. */
export class Failed extends Error {
  /** True when the same request may well work a moment later. */
  again: boolean
  constructor(message: string, again: boolean) {
    super(message)
    this.again = again
  }
}

export const NOBODY_THERE = 'The server cannot be reached. If it was asleep, wait a minute and try again.'

export async function call<T = unknown>(url: string, init?: RequestInit): Promise<T> {
  let r: Response, text: string
  try {
    r = await fetch(url, init)
    text = await r.text()
  } catch {
    throw new Failed(NOBODY_THERE, true)
  }
  return understand(r, text) as T
}

function understand(r: Response, text: string): unknown {
  let body: unknown = null, understood = true
  try {
    body = text ? JSON.parse(text) : null
  } catch {
    // While a server starts, the hosting service answers with a page of its own.
    understood = false
  }
  const again = !understood || [502, 503, 504].includes(r.status)
  if (!r.ok || !understood) throw new Failed((body as { message?: string } | null)?.message ?? (again ? NOBODY_THERE : 'Something went wrong. Try again.'), again)
  return body
}

/** Saves a PDF that the server has to make first. With a plain link nothing would move until then, and a mistake would take the place of the page. */
export async function save(url: string, name: string) {
  let r: Response, file: Blob | null = null, text = ''
  try {
    r = await fetch(url)
    if (r.ok && r.headers.get('content-type')?.startsWith('application/pdf')) file = await r.blob()
    else text = await r.text()
  } catch {
    throw new Failed(NOBODY_THERE, true)
  }
  if (!file) {
    understand(r, text)
    throw new Failed('Something went wrong. Try again.', false)
  }
  const link = document.createElement('a')
  link.href = URL.createObjectURL(file)
  link.download = name
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 60_000)
}

/** Seconds before each new try. Together they are longer than a server that was asleep needs to start. */
export const PAUSES = [2, 5, 10, 20, 30, 30]

/** For an upload. A connection that is gone for a moment must not cost all of it. The server knows what it has already, so nothing is there twice. */
export async function callAgain<T = unknown>(url: string, init: RequestInit, onWait: (waiting: boolean) => void): Promise<T> {
  for (let i = 0; ; i++) {
    try {
      const answer = await call<T>(url, init)
      onWait(false)
      return answer
    } catch (e) {
      if (!(e instanceof Failed && e.again) || i === PAUSES.length) throw e
      onWait(true)
      await new Promise((go) => setTimeout(go, PAUSES[i] * 1000))
    }
  }
}

/** For something that the server may be told about twice, when no answer came back. Browsers have crypto.randomUUID only on https pages and on localhost. */
export const newId = () => crypto.randomUUID?.() ?? '10000000-1000-4000-8000-100000000000'.replace(/[018]/g, (c) => (Number(c) ^ (crypto.getRandomValues(new Uint8Array(1))[0] & (15 >> (Number(c) / 4)))).toString(16))

export const post = <T = unknown>(url: string, body: unknown) =>
  call<T>(url, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })

/**
 * A forgotten tab would keep the online database awake for days, and that has only so many free hours a month. So a page
 * rests while it is hidden, or when nobody has touched it for half an hour, and goes on as soon as somebody is back.
 */
let touched = Date.now()
const BACK = 'somebody-is-back'
const leftAlone = () => Date.now() - touched > 30 * 60 * 1000
const touch = () => {
  const back = leftAlone()
  touched = Date.now()
  if (back) window.dispatchEvent(new Event(BACK))
}
for (const sign of ['pointerdown', 'keydown', 'wheel', 'touchmove']) window.addEventListener(sign, touch, { capture: true, passive: true })
// The browser also reports a move when only the page moves under a mouse that lies still.
window.addEventListener('pointermove', (e) => (e.movementX || e.movementY) && touch(), { capture: true, passive: true })
document.addEventListener('visibilitychange', () => document.hidden || touch())

/** Pages ask more often than this while they show work that is going on. They follow it to its end. */
const NOTHING_GOES_ON = 4000

/**
 * Loads data and, while `every` returns a number, loads it again after that many milliseconds. While the server starts or is
 * busy, it asks until there is an answer. `late` is true when one takes so long that a visitor begins to wonder.
 *
 * @param light for a request that the database has nothing to do with. It goes on while nobody touches the page
 */
export function useLoad<T>(url: string | null, every?: (data: T) => number | null, light = false) {
  const [data, setData] = useState<T | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [late, setLate] = useState(false)
  const [turn, setTurn] = useState(0)
  const interval = useRef(every)
  interval.current = every

  useEffect(() => {
    if (!url) return
    let stopped = false
    let resting = false
    let timer: number | undefined, patience: number | undefined
    const load = async () => {
      let wait: number | null = null
      patience = window.setTimeout(() => setLate(true), 5000)
      try {
        const next = await call<T>(url)
        if (stopped) return
        setData(next)
        setError(null)
        wait = interval.current?.(next) ?? null
      } catch (e) {
        if (stopped) return
        setError((e as Error).message)
        wait = interval.current || (e as Failed).again ? 5000 : null
      }
      window.clearTimeout(patience)
      setLate(false)
      if (wait) timer = window.setTimeout(() => (document.hidden || (!light && wait >= NOTHING_GOES_ON && leftAlone()) ? (resting = true) : load()), wait)
    }
    const wake = () => {
      if (document.hidden || !resting) return
      resting = false
      load()
    }
    document.addEventListener('visibilitychange', wake)
    window.addEventListener(BACK, wake)
    load()
    return () => {
      stopped = true
      window.clearTimeout(timer)
      window.clearTimeout(patience)
      document.removeEventListener('visibilitychange', wake)
      window.removeEventListener(BACK, wake)
    }
  }, [url, turn])

  return { data, error, late, reload: useCallback(() => setTurn((n) => n + 1), []) }
}

/** "1 Jan, 05:36 am". Where there is little room, it breaks only after the comma. */
export const when = (iso: string) =>
  new Date(iso).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' }).split(', ').map((part) => part.replaceAll(' ', '\u00a0')).join(', ')

/** "28 April 2025", for a day without a time. */
export const day = (iso: string) => new Date(`${iso}T00:00:00`).toLocaleDateString('en-IN', { day: 'numeric', month: 'long', year: 'numeric' })

export function duration(from: string | null, to: string | null) {
  if (!from || !to) return ''
  return seconds((new Date(to).getTime() - new Date(from).getTime()) / 1000)
}

/** "5 min", "2 h 5 min" or "3 days 4 h", for something that is going on since then. */
export function since(iso: string) {
  const minutes = Math.max(0, Math.floor((Date.now() - new Date(iso).getTime()) / 60000)), hours = Math.floor(minutes / 60), days = Math.floor(hours / 24)
  if (minutes < 1) return 'less than a minute'
  if (days > 0) return `${days} day${days === 1 ? '' : 's'}${hours % 24 ? ` ${hours % 24} h` : ''}`
  return hours > 0 ? `${hours} h${minutes % 60 ? ` ${minutes % 60} min` : ''}` : `${minutes} min`
}

export const howLong = (minutes: number) =>
  minutes % 60 === 0 ? `${minutes / 60} hour${minutes === 60 ? '' : 's'}` : `${minutes} minute${minutes === 1 ? '' : 's'}`

export function seconds(s: number) {
  if (s < 1) return `${Math.max(1, Math.round(s * 1000))} ms`
  return s < 60 ? `${s.toFixed(1)} s` : `${Math.floor(s / 60)} min ${Math.round(s % 60)} s`
}
