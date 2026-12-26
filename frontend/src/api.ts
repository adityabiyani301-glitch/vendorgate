import { useCallback, useEffect, useRef, useState } from 'react'

export type Status = 'PROCESSING' | 'APPROVED' | 'PENDING' | 'REJECTED' | 'FAILED'
export type Owner = 'VENDOR' | 'REVIEWER' | null
export type Outcome = 'PASS' | 'NOTE' | 'VENDOR_ACTION' | 'REVIEW' | 'REJECT'
export type StageStatus = 'WAITING' | 'RUNNING' | 'PASSED' | 'ATTENTION' | 'FAILED' | 'SKIPPED'

export interface CaseRow {
  id: string; ref: string; vendorName: string | null; status: Status; owner: Owner; summary: string | null
  batchId: string | null; round: number; decidedBy: string | null; createdAt: string; seconds: number | null; fileName: string | null
}
export interface Finding {
  code: string; group: string; outcome: Outcome; title: string; explanation: string
  evidence: { source: string; value: string }[]; vendorMessage: string | null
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
export interface CaseDetail {
  id: string; ref: string; vendorName: string | null; status: Status; owner: Owner; summary: string | null; decidedBy: string | null
  round: number; batchId: string | null; sample: string | null; createdAt: string
  runs: Run[]; comparison: CompareRow[]; missingDocuments: string[]; foreign: boolean
  reminders: { sent: number; max: number; reached: boolean; nextAt: string } | null; vendorSeenAt: string | null
  onFile: { vendorCode: string; legalName: string; phone: string } | null
  files: { id: string; round: number; fileName: string; size: number; pages: number; uploadedAt: string; originalKind: 'JPEG' | 'PNG' | 'WORD' | null }[]
  emails: Email[]
  audit: { id: number; at: string; actor: string; action: string; detail: string | null }[]
}
export interface Stats {
  total: number; approved: number; rejected: number; waitingVendor: number; waitingReviewer: number; processing: number
  sorting: { files: number; read: number }
  handledAutomatically: number; medianSeconds: number | null; reasons: { title: string; count: number }[]
}
/** What is known about one detail on a page. */
export type BoxState = 'WRONG' | 'MISSING' | 'CHECK' | 'RIGHT' | 'READ' | 'TAKEN' | 'BLANK'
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
  firstPage: number; lastPage: number; readBy: string | null; boxes: SheetBox[]
}
export interface Sheet {
  ready: boolean; aiReady: boolean; files: { id: string; fileName: string; pages: number }[]
  docs?: SheetDoc[]; counts?: Partial<Record<BoxState, number>>; unread?: string[]; short?: string[]
}
/** A folder or many files: first all files are read, then every vendor gets a case. */
export interface UploadState { status: 'RECEIVING' | 'SORTING' | 'DONE' | 'FAILED'; files: number; read: number; vendors: number }
export interface AppStatus {
  reminderMinutes: number; aiReady: boolean; aiModel: string; aiUsedToday: number; aiDailyLimit: number; emailReady: boolean; resetNeedsPin: boolean; maxFiles: number
}
export interface Sample {
  id: string; title: string; description: string; expected: Status; expectedOwner: Owner; scanned: boolean; variants: number
}
export interface MailMessage extends Email { from: string; caseId: string; ref: string; vendorName: string | null; bulk: boolean }
export interface InboxState { address: string | null; sent: number; sentToday: number; waiting: number; missing: number; nextTry: string | null; problem: string | null }
/** The address "none" stands for the emails to vendors whose address nobody knows. */
export interface Mailboxes {
  total: number; inbox: InboxState
  boxes: { address: string; count: number; latestAt: string; latestSubject: string; vendorName: string | null }[]
}
export interface VendorRow {
  id: number; vendorCode: string; legalName: string; tradeName: string | null; entityType: string | null; pan: string | null; gstin: string | null; state: string | null
  country: string | null; taxNumber: string | null; bankCode: string | null
  email: string; phone: string; bankName: string | null; accountNumber: string; ifsc: string | null; onboardedAt: string; caseId: string | null; changes: number
}

export async function call<T = unknown>(url: string, init?: RequestInit): Promise<T> {
  let r: Response
  try {
    r = await fetch(url, init)
  } catch {
    throw new Error('The server cannot be reached. If it was asleep, wait a minute and try again.')
  }
  const text = await r.text()
  let body: unknown = null
  try {
    body = text ? JSON.parse(text) : null
  } catch {
    /* the message below covers it */
  }
  if (!r.ok) throw new Error((body as { message?: string } | null)?.message ?? 'Something went wrong. Try again.')
  return body as T
}

export const post = <T = unknown>(url: string, body: unknown) =>
  call<T>(url, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })

/** Loads data and, while `every` returns a number, loads it again after that many milliseconds. */
export function useLoad<T>(url: string | null, every?: (data: T) => number | null) {
  const [data, setData] = useState<T | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [turn, setTurn] = useState(0)
  const interval = useRef(every)
  interval.current = every

  useEffect(() => {
    if (!url) return
    let stopped = false
    let timer: number | undefined
    const load = async () => {
      let wait: number | null = null
      try {
        const next = await call<T>(url)
        if (stopped) return
        setData(next)
        setError(null)
        wait = interval.current?.(next) ?? null
      } catch (e) {
        if (stopped) return
        setError((e as Error).message)
        wait = interval.current ? 5000 : null
      }
      if (wait) timer = window.setTimeout(load, wait)
    }
    load()
    return () => {
      stopped = true
      window.clearTimeout(timer)
    }
  }, [url, turn])

  return { data, error, reload: useCallback(() => setTurn((n) => n + 1), []) }
}

export const when = (iso: string) =>
  new Date(iso).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })

export function duration(from: string | null, to: string | null) {
  if (!from || !to) return ''
  return seconds((new Date(to).getTime() - new Date(from).getTime()) / 1000)
}

export const howLong = (minutes: number) =>
  minutes % 60 === 0 ? `${minutes / 60} hour${minutes === 60 ? '' : 's'}` : `${minutes} minute${minutes === 1 ? '' : 's'}`

export function seconds(s: number) {
  if (s < 1) return `${Math.max(1, Math.round(s * 1000))} ms`
  return s < 60 ? `${s.toFixed(1)} s` : `${Math.floor(s / 60)} min ${Math.round(s % 60)} s`
}
