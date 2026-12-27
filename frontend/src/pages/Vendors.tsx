import { useState } from 'react'
import { Link } from 'react-router-dom'
import { Search } from 'lucide-react'
import { useLoad, when, type VendorRow } from '../api'
import { Dialog, ErrorNote } from '../ui'

interface Change { changedAt: string; field: string; oldValue: string | null; newValue: string; actor: string; caseId: string | null }

export default function Vendors() {
  const [q, setQ] = useState('')
  const [open, setOpen] = useState<VendorRow | null>(null)
  const { data, error } = useLoad<VendorRow[]>(`/api/vendors?${new URLSearchParams({ q })}`, () => 5000)
  return (
    <>
      <header className="page"><div><h1>Vendors</h1><p>Businesses we already work with. New submissions are compared with these records. All of them are made up.</p></div></header>
      <ErrorNote>{error}</ErrorNote>
      <section className="card">
        <div className="toolbar"><label className="search"><Search size={16} aria-hidden />
          <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Name, PAN or vendor number" aria-label="Search vendors" /></label>
          <span className="soft">{data?.length} shown</span></div>
        <div className="scroll"><table>
          <thead><tr><th>Number</th><th>Name</th><th>PAN</th><th>GSTIN</th><th>Bank account</th><th>Added</th><th>Changes</th></tr></thead>
          <tbody>{data?.map((v) => (
            <tr key={v.id}>
              <td>{v.vendorCode}</td>
              <td>{v.legalName}{v.tradeName && <small className="block soft">Trades as {v.tradeName}</small>}</td>
              {v.taxNumber ? <td colSpan={2}><span className="code">{v.taxNumber}</span><small className="block soft">Tax number, {v.country}</small></td>
                : <><td className="code">{v.pan}</td><td className="code">{v.gstin}</td></>}
              <td className="code">{v.accountNumber}<small className="block soft">{[v.bankName, v.ifsc ?? v.bankCode].filter(Boolean).join(', ')}</small></td>
              <td className="nowrap">{v.caseId ? <Link to={`/cases/${v.caseId}`}>{when(v.onboardedAt)}</Link> : 'Earlier'}</td>
              <td>{v.changes > 0 ? <button className="text" onClick={() => setOpen(v)}>{v.changes} saved</button> : 'None'}</td>
            </tr>))}</tbody>
        </table></div>
        {data?.length === 0 && <div className="empty"><h2>No vendor matches</h2><p>Try part of the name, or the PAN.</p></div>}
      </section>
      {open && <Changes v={open} onClose={() => setOpen(null)} />}
    </>
  )
}

function Changes({ v, onClose }: { v: VendorRow; onClose: () => void }) {
  const { data } = useLoad<Change[]>(`/api/vendors/${v.id}/history`)
  return (
    <Dialog title={`Changes to ${v.legalName}`} onClose={onClose}>
      <table><thead><tr><th>When</th><th>Detail</th><th>Before</th><th>After</th><th>Approved by</th></tr></thead>
        <tbody>{data?.map((h, i) => <tr key={i}><td className="nowrap">{when(h.changedAt)}</td><td>{h.field}</td><td className="code">{h.oldValue}</td>
          <td className="code">{h.newValue}</td><td>{h.caseId ? <Link to={`/cases/${h.caseId}`}>{h.actor}</Link> : h.actor}</td></tr>)}</tbody></table>
    </Dialog>
  )
}
