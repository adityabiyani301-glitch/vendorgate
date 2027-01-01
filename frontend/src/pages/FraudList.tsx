import { useState } from 'react'
import { Link } from 'react-router-dom'
import { AlertTriangle, Search, ShieldAlert } from 'lucide-react'
import { day, useLoad, type FraudRow } from '../api'
import { Dialog, ErrorNote, SafePicture, Wait } from '../ui'

const kind = (v: FraudRow) => v.kind === 'FRAUD' ? <span className="badge bad"><ShieldAlert aria-hidden />Fraud</span>
  : <span className="badge person"><AlertTriangle aria-hidden />Defaulter</span>
const flagged = (v: FraudRow) => (v.cases > 0 ? <Link to={`/?fraud=${encodeURIComponent(v.code)}`}>{v.cases} case{v.cases === 1 ? '' : 's'}</Link> : 'None')

export default function FraudList() {
  const [q, setQ] = useState('')
  const [open, setOpen] = useState<FraudRow | null>(null)
  const { data, error } = useLoad<FraudRow[]>(`/api/fraud-list?${new URLSearchParams({ q })}`, () => 5000)
  return (
    <>
      <header className="page"><h1>Fraud list</h1>{data && <span className="soft">{data.length} shown</span>}
        <label className="search"><Search size={18} aria-hidden />
          <input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Name, PAN, account or phone" aria-label="Search the fraud list" /></label></header>
      <p className="intro">Vendors who cheated somebody or did not pay what they owed. Every submission is compared with all of them, detail by detail, and flagged when something is the same or nearly the same. All of them are made up.</p>
      <ErrorNote>{error}</ErrorNote>
      <section>
        <div className="scroll"><table className="stack names">
          <thead><tr><th>Vendor</th><th>Why it is on the list</th><th>PAN and GSTIN</th><th>Bank account</th><th>Flagged</th></tr></thead>
          <tbody>{data?.map((v) => (
            <tr key={v.code}>
              <td><button className="text left" onClick={() => setOpen(v)}>{v.legalName}</button><small className="block soft">{[v.code, v.tradeName && `trades as ${v.tradeName}`, v.contactName].filter(Boolean).join(', ')}</small></td>
              <td className="reason">{kind(v)}<small className="block">{v.reason}</small></td>
              <td className="digits" data-label={v.taxNumber ? undefined : 'PAN and GSTIN'}>{v.taxNumber ?? v.pan}<small className="block soft">{v.taxNumber ? `Tax number, ${v.country}` : v.gstin}</small></td>
              <td className="digits" data-label="Bank account">{v.accountNumber}<small className="block soft">{[v.bankName, v.ifsc ?? v.bankCode].filter(Boolean).join(', ')}</small></td>
              <td className="nowrap" data-label="Flagged">{flagged(v)}</td>
            </tr>))}</tbody>
        </table></div>
        {!data && !error && <div className="empty"><Wait>Loading the list</Wait></div>}
        {data?.length === 0 && <div className="empty"><h2>{q.trim() ? 'Nobody on the list matches' : 'The fraud list is empty'}</h2><p>{q.trim() ? 'Try part of a name, a PAN or a phone number.' : 'Add a vendor in the database table fraud_vendors.'}</p></div>}
      </section>
      {data && <p className="soft small below">To put a vendor on the list, add a row to the database table <span className="code">fraud_vendors</span>. Only the name is needed. It counts from the next check on.</p>}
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
        {v.signed && <div><dt>Signature</dt><dd><SafePicture className="onform" src={`/api/fraud-list/${v.code}/signature`} alt={`Signature of ${v.legalName}`} /></dd></div>}</dl>
      <p>Flagged because of it: {flagged(v)}</p>
    </Dialog>
  )
}
