import { Link } from 'react-router-dom'
import { useLoad, when, type Alike } from '../api'
import { Versus } from '../compare'
import { StatusBadge } from '../ui'

/** Only a person can tell whether two businesses belong together. A second copy of the same papers needs no such look. */
const SAME_PAPERS = ['file', 'business']

/**
 * When something of this submission is also at another vendor or in another case, such as its bank account: which one that
 * is, and the details of both next to each other. Nothing at all for every other case.
 */
export function Shared({ id, run }: { id: string; run: string }) {
  const { data } = useLoad<{ list: Alike[]; more: number }>(`/api/cases/${id}/like?run=${run}`)
  if (!data || data.list.length === 0) return null
  const own = data.list.every((a) => a.shared.every((s) => SAME_PAPERS.includes(s)))
  return (
    <section className="shared">
      <h2>{own ? 'We have seen this before' : `Shares something with ${data.list.length + data.more === 1 ? 'another vendor' : `${data.list.length + data.more} others`}`}</h2>
      {!own && <p className="soft">This can be one company with two businesses, or one person who poses as two. Compare both sides before you decide.</p>}
      {data.list.map((a) => <One key={a.code} a={a} />)}
      {data.more > 0 && <p className="soft small">{data.more} more share the same. Only the first {data.list.length} are compared here.</p>}
    </section>)
}

function One({ a }: { a: Alike }) {
  const copy = a.shared.every((s) => SAME_PAPERS.includes(s))
  const alike = a.rows.filter((r) => r.match === 'SAME' || r.match === 'ALMOST').map((r) => r.source.toLowerCase())
  const text = (
    <>
      <p>{a.vendorCode ? 'A vendor in our list' : 'A case'}{a.createdAt && ` from ${when(a.createdAt)}`}{a.vendorCode && a.ref && <>, added by <Link to={`/cases/${a.caseId}`}>{a.ref}</Link></>}.
        {alike.length > 0 ? ` The same or almost the same: ${alike.join(', ')}.` : ' Nothing else is alike.'}</p>
      {a.rows.length > 0 ? <Versus rows={a.rows} other={`In ${a.code}`} /> : <p className="soft">Its details are not there any more.</p>}
    </>)
  return (
    <article className="card">
      <header><h3>Same {a.shared.join(' and ')} as <Link to={a.caseId && !a.vendorCode ? `/cases/${a.caseId}` : `/vendors?q=${encodeURIComponent(a.code)}`}>{a.code}</Link>{a.name && `, ${a.name}`}</h3>
        {a.status && !a.vendorCode && <StatusBadge status={a.status} owner={a.owner} />}</header>
      {copy ? <details><summary>Compare both</summary>{text}</details> : text}
    </article>)
}
