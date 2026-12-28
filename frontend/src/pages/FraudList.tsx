import { useState } from 'react'
import { Link } from 'react-router-dom'
import { AlertTriangle, Search, ShieldAlert } from 'lucide-react'
import { day, useLoad, type FraudRow } from '../api'
import { Dialog, ErrorNote } from '../ui'

const kind = (v: FraudRow) => v.kind === 'FRAUD' ? <span className="badge fraud"><ShieldAlert size={14} aria-hidden />Fraud</span>
  : <span className="badge person"><AlertTriangle size={14} aria-hidden />Defaulter</span>
const flagged = (v: FraudRow) => (v.cases > 0 ? <Link to={`/?fraud=${encodeURIComponent(v.code)}`}>{v.cases} case{v.cases === 1 ? '' : 's'}</Link> : 'None')

export default function FraudList() {
  const [q, setQ] = useState('')
  const [open, setOpen] = useState<FraudRow | null>(null)
  const { data, error } = useLoad<FraudRow[]>(`/api/fraud-list?${new URLSearchParams({ q })}`, () => 5000)
  return (
    <>
      <header className="page"><div><h1>Fraud list</h1><p>Vendors who cheated somebody or did not pay what they owed. Every submission is compared with all of them, detail by detail, and flagged when something is the same or nearly the same. All of them are made up.</p></div></header>
      <ErrorNote>{error}</ErrorNote>
      <section className="card">
        <div className="toolbar"><label className="search"><Search size={16} aria-hidden />
          <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Name, person, PAN, account, phone" aria-label="Search the fraud list" /></label>
          <span className="soft">{data?.length} shown</span></div>
        <div className="scroll"><table>
          <thead><tr><th>Number</th><th>Name</th><th>Why it is on the list</th><th>PAN and GSTIN</th><th>Bank account</th><th>Flagged</th></tr></thead>
          <tbody>{data?.map((v) => (
            <tr key={v.code}>
              <td className="nowrap">{v.code}</td>
              <td><button className="text left" onClick={() => setOpen(v)}>{v.legalName}</button>{v.tradeName && <small className="block soft">Trades as {v.tradeName}</small>}{v.contactName && <small className="block soft">{v.contactName}</small>}</td>
              <td className="reason">{kind(v)}<small className="block">{v.reason}</small></td>
              {v.taxNumber ? <td><span className="code">{v.taxNumber}</span><small className="block soft">Tax number, {v.country}</small></td>
                : <td className="code">{v.pan}<span className="block">{v.gstin}</span></td>}
              <td className="code">{v.accountNumber}<small className="block soft">{[v.bankName, v.ifsc ?? v.bankCode].filter(Boolean).join(', ')}</small></td>
              <td className="nowrap">{flagged(v)}</td>
            </tr>))}</tbody>
        </table></div>
        {data?.length === 0 && <div className="empty"><h2>{q.trim() ? 'Nobody on the list matches' : 'The fraud list is empty'}</h2><p>{q.trim() ? 'Try part of a name, a PAN or a phone number.' : 'Add a vendor in the database table fraud_vendors.'}</p></div>}
      </section>
      <p className="soft small below">To put a vendor on the list, add a row to the database table <span className="code">fraud_vendors</span>. Only the name is needed. It counts from the next check on.</p>
      {open && <Entry v={open} onClose={() => setOpen(null)} />}
    </>
  )
}

/** Everything that is known about one of them. A submission is compared with each of these details. */
function Entry({ v, onClose }: { v: FraudRow; onClose: () => void }) {
  const rows: [string, string | null][] = [
    ['Business name', v.legalName], ['Trading name', v.tradeName], ['Type of business', v.entityType], ['Contact person', v.contactName], ['PAN', v.pan], ['GSTIN', v.gstin], ['Tax number', v.taxNumber], ['Country', v.country],
    ['Address', v.address], ['State', v.state], ['Phone', v.phone], ['Email', v.email], ['Bank name', v.bankName], ['Account holder', v.accountHolder], ['Account number', v.accountNumber], ['IFSC', v.ifsc], ['Bank code', v.bankCode],
  ]
  return (
    <Dialog title={`${v.code}, ${v.legalName}`} onClose={onClose}>
      <p>{kind(v)} On the list since {day(v.since)}. {v.reason}</p>
      <dl className="entry">{rows.filter(([, value]) => value).map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}
        {v.signed && <div><dt>Signature</dt><dd><img className="onform" src={`/api/fraud-list/${v.code}/signature`} alt={`Signature of ${v.legalName}`} /></dd></div>}</dl>
      <p>Flagged because of it: {flagged(v)}</p>
    </Dialog>
  )
}
