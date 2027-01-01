import type { AppStatus, CaseRow, FraudRow, InboxState, MailMessage, Stats, VendorRow } from '../src/api'

/**
 * Takes the place of the server in the saved copy of this website, which is only files. It gives the answers that make.mjs
 * has fetched from the live website, and does the searching and filtering that the server does otherwise.
 */
declare const __SAVED__: { at: string; live: string; originals: Record<string, string> }
/** When the copy was made, and the address of the live website. */
export const SAVED_AT = __SAVED__.at, LIVE = __SAVED__.live
export const BASE = import.meta.env.BASE_URL

interface Lists {
  status: AppStatus; stats: Stats; cases: CaseRow[]; vendors: VendorRow[]; countries: unknown; histories: Record<string, unknown>; uploads: Record<string, unknown>
  fraudList: FraudRow[]; mail: MailMessage[]; inbox: InboxState
  /** The cases behind each reason on the dashboard. */
  reasons: Record<string, string[]>
}
interface SavedCase { detail: unknown; marks: unknown; investigations: unknown; original: unknown; sheets: Record<string, unknown>; like: Record<string, unknown> }

// A web server adds a slash to the address of a folder. Without this, the menu would not know which page is open.
if (location.pathname.length > BASE.length && location.pathname.endsWith('/')) history.replaceState(history.state, '', location.pathname.slice(0, -1) + location.search + location.hash)

const ONLY_LIVE = 'This is a saved copy. Uploading, sending and deciding only work on the live website'
const kept = new Map<string, Promise<unknown>>()

/** Everything is fetched once. What did not arrive is fetched again the next time. */
function load<T>(name: string): Promise<T> {
  let answer = kept.get(name)
  if (!answer) {
    answer = fetch(`${BASE}answers/${name}.json`).then((r) => {
      if (!r.ok) throw new Error(`${name} ${r.status}`)
      return r.json()
    })
    kept.set(name, answer)
    answer.catch(() => kept.delete(name))
  }
  return answer as Promise<T>
}

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } })
const gone = () => json({ message: 'This is not in the saved copy' }, 404)

/** Like fetch, for the addresses of the server. */
export async function ask(url: string, init?: RequestInit): Promise<Response> {
  if ((init?.method ?? 'GET') !== 'GET') return json({ message: ONLY_LIVE }, 409)
  const { pathname, searchParams } = new URL(url, location.origin), of = (name: string) => searchParams.get(name)?.trim() ?? ''
  const [, , what, id, part] = pathname.split('/')
  if (what === 'version') return json({ started: SAVED_AT })
  const all = await load<Lists>('lists')
  const has = (...texts: (string | null)[]) => !of('q') || texts.some((t) => t?.toLowerCase().includes(of('q').toLowerCase()))

  if (what === 'status') return json(all.status)
  if (what === 'stats') return json(all.stats)
  if (what === 'uploads') return all.uploads[id] ? json(all.uploads[id]) : gone()
  if (what === 'cases' && !id) {
    const reason = of('reason'), status = of('status'), owner = of('owner'), fraud = of('fraud'), batch = of('batch')
    const rows = all.cases.filter((c) => (!reason || all.reasons[reason]?.includes(c.id)) && (!status || c.status === status) && (!owner || c.owner === owner) && (!batch || c.batchId === batch)
      && (!fraud || c.fraudCode === fraud || (fraud === 'any' && c.fraud !== null && c.fraud !== 'CLEARED')) && has(c.vendorName, c.ref))
    const size = Number(of('size')) || 25, from = size * (Number(of('page')) || 0)
    return json({ total: rows.length, rows: rows.slice(from, from + size) })
  }
  if (what === 'cases') {
    if (!all.cases.some((c) => c.id === id)) return gone()
    if (part === 'report.pdf') return fetch(`${BASE}reports/${id}.pdf`)
    const one = await load<SavedCase>(`cases/${id}`)
    if (!part) return json(one.detail)
    if (part === 'sheet' || part === 'like') return json((part === 'sheet' ? one.sheets : one.like)[of('run')] ?? null)
    if (part === 'original') return of('q') ? json({ message: ONLY_LIVE }, 409) : json(one.original)
    return part === 'marks' || part === 'investigations' ? json(one[part]) : gone()
  }
  if (what === 'vendors') {
    if (id === 'countries') return json(all.countries)
    if (id) return json(all.histories[id] ?? [])
    return json(all.vendors.filter((v) => (!of('country') || (v.country ?? 'India') === of('country')) && has(v.legalName, v.tradeName, v.pan, v.vendorCode, v.gstin, v.taxNumber)).slice(0, 300))
  }
  if (what === 'fraud-list') return json(all.fraudList.filter((v) => has([v.code, v.kind, v.reason, v.legalName, v.tradeName, v.pan, v.gstin, v.address, v.contactName, v.email, v.phone, v.bankName,
    v.accountHolder, v.accountNumber, v.ifsc, v.country, v.taxNumber, v.bankCode].filter(Boolean).join(' '))))
  if (what === 'mailboxes') {
    const batch = of('batch'), ofBatch = new Set(all.cases.filter((c) => c.batchId === batch).map((c) => c.id)), address = (m: MailMessage) => m.to?.toLowerCase() ?? 'none'
    const mail = all.mail.filter((m) => (!batch || ofBatch.has(m.caseId)) && has(m.to, m.subject, m.vendorName, m.ref))
    if (id === 'messages') {
      const rows = mail.filter((m) => !of('address') || address(m) === of('address').toLowerCase())
      return json({ total: rows.length, rows: rows.slice(0, Number(of('size')) || 50) })
    }
    // The newest email comes first, so the first one of each address is its latest.
    const boxes = [...new Set(mail.map(address))].map((a) => {
      const its = mail.filter((m) => address(m) === a)
      return { address: a, count: its.length, latestAt: its[0].createdAt, latestSubject: its[0].subject, vendorName: its[0].vendorName }
    })
    return json({ boxes, total: mail.length, inbox: all.inbox })
  }
  return gone()
}

/** Where a picture or a PDF of the server is in this copy. Anything that it does not have leads to the live website. */
export function where(url: string): string {
  const [path, place] = url.split('#'), hash = place ? `#${place}` : ''
  const [, , what, id, part, n] = path.split('/')
  if (what === 'files' && !part) return `${BASE}files/${id}.pdf${hash}`
  if (what === 'files' && part === 'page') return `${BASE}files/${id}-${n}.jpg`
  if (what === 'files' && part === 'original' && __SAVED__.originals[id]) return `${BASE}files/${id}-original.${__SAVED__.originals[id]}`
  if (what === 'fraud-list' && part === 'signature') return `${BASE}signatures/${id}.png`
  return LIVE + url
}
