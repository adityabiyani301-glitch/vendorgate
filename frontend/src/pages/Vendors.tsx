import { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { Search } from 'lucide-react'
import { useLoad, when, type VendorRow } from '../api'
import { Dialog, ErrorNote, Wait } from '../ui'

interface Change { changedAt: string; field: string; oldValue: string | null; newValue: string; actor: string; caseId: string | null }
const date = (iso: string) => new Date(iso).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' })

export default function Vendors() {
  const [params] = useSearchParams()
  const [q, setQ] = useState(params.get('q') ?? '')
  const [country, setCountry] = useState('')
  const [open, setOpen] = useState<VendorRow | null>(null)
  const { data, error } = useLoad<VendorRow[]>(`/api/vendors?${new URLSearchParams({ q, country })}`, () => 5000)
  const countries = useLoad<{ country: string; count: number }[]>('/api/vendors/countries', () => 5000).data
  const total = countries?.reduce((n, c) => n + c.count, 0)
  // The last vendor of a country can be gone, for example after a sample ran again.
  useEffect(() => { if (country && countries && !countries.some((c) => c.country === country)) setCountry('') }, [countries, country])
  return (
    <>
      <header className="page"><h1>Vendors</h1>
        <select className="countries" value={country} onChange={(e) => setCountry(e.target.value)} aria-label="Country">
          <option value="">All countries</option>{countries?.map((c) => <option key={c.country} value={c.country}>{c.country} ({c.count})</option>)}</select>
        <label className="search"><Search size={18} aria-hidden />
          <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Name, tax ID or vendor number" aria-label="Search vendors" /></label></header>
      <p className="intro">{total !== undefined && `${total} approved vendors. `}New submissions are compared with these. All are made up.{data && data.length > 0 && (q.trim() || country) && ` ${data.length} match your search.`}
        {data?.length === 300 && ' The newest 300 are shown.'}</p>
      <ErrorNote>{error}</ErrorNote>
      <section>
        <div className="scroll"><table className="stack names">
          <thead><tr><th>Vendor</th><th>Country</th><th>Tax ID</th><th>GSTIN</th><th>Bank account</th><th>Added</th></tr></thead>
          <tbody>{data?.map((v) => (
            <tr key={v.id}>
              <td>{v.legalName}<small className="block soft">{v.vendorCode}{v.tradeName && `, trades as ${v.tradeName}`}</small></td>
              <td data-label="Country">{v.country ?? 'India'}</td>
              <td data-label="Tax ID"><span className="tax">{v.taxNumber ?? v.pan}</span><small className="block soft">{v.taxNumber ? 'Tax number' : 'PAN'}</small></td>
              <td className="gst" data-label="GSTIN">{v.gstin ?? <span className="soft">Not used</span>}</td>
              <td data-label="Bank account"><Account v={v} /></td>
              <td className="nowrap" data-label="Added">{v.caseId ? <Link to={`/cases/${v.caseId}`} title="Open the case of this vendor">{date(v.onboardedAt)}</Link> : date(v.onboardedAt)}
                {v.changes > 0 && <small className="block"><button className="text" onClick={() => setOpen(v)}>{v.changes} change{v.changes === 1 ? '' : 's'}</button></small>}</td>
            </tr>))}</tbody>
        </table></div>
        {!data && !error && <div className="empty"><Wait>Loading the vendors</Wait></div>}
        {data?.length === 0 && <div className="empty"><h2>No vendor matches</h2><p>Try part of the name, the tax ID, or all countries.</p></div>}
      </section>
      {open && <Changes v={open} onClose={() => setOpen(null)} />}
    </>
  )
}

/** Only the end of the number is on the screen until somebody asks for all of it. */
function Account({ v }: { v: VendorRow }) {
  const [all, setAll] = useState(false)
  const code = v.ifsc ?? v.bankCode
  return (
    <>
      <span className="account">{all ? v.accountNumber : `Ends in ${v.accountNumber.slice(-4)}`}
        <button className="text" onClick={() => setAll(!all)} aria-label={`${all ? 'Hide' : 'Show'} the bank account of ${v.legalName}`}>{all ? 'Hide' : 'Show'}</button></span>
      <small className="block soft any">{[v.bankName, all && code].filter(Boolean).join(', ')}</small>
    </>)
}

function Changes({ v, onClose }: { v: VendorRow; onClose: () => void }) {
  const { data, error } = useLoad<Change[]>(`/api/vendors/${v.id}/history`)
  return (
    <Dialog title={`Changes to ${v.legalName}`} onClose={onClose}>
      <div className="scroll"><table className="stack"><thead><tr><th>When</th><th>Detail</th><th>Before</th><th>After</th><th>Approved by</th></tr></thead>
        <tbody>{data?.map((h, i) => <tr key={i}><td className="nowrap">{when(h.changedAt)}</td><td data-label="Detail">{h.field}</td><td data-label="Before">{h.oldValue ?? <span className="soft">Not recorded</span>}</td>
          <td data-label="After">{h.newValue}</td><td data-label="Approved by">{h.caseId ? <Link to={`/cases/${h.caseId}`}>{h.actor}</Link> : h.actor}</td></tr>)}</tbody></table></div>
      {!data && (error ? <ErrorNote>{error}</ErrorNote> : <Wait>Loading the changes</Wait>)}
    </Dialog>
  )
}
