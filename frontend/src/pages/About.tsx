import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { RotateCcw } from 'lucide-react'
import { post, useLoad, type AppStatus } from '../api'
import { Dialog, ErrorNote } from '../ui'

/** What the name and the logo mean, and the button that starts the demo again. The first letters give the name. */
export default function About() {
  const go = useNavigate()
  const [resetting, setResetting] = useState(false)
  return (
    <>
      <header className="page"><h1>About Sentinel</h1></header>
      <p className="intro">Vendor Onboarding. Every vendor checked before approval.</p>
      <dl className="facts">
        <div><dt>Full form</dt><dd><b>S</b>ubmission <b>E</b>valuation with <b>N</b>ame, <b>T</b>ax and <b>I</b>dentity checks, <b>N</b>otification, <b>E</b>scalation and <b>L</b>ogging.</dd></div>
        <div><dt>Logo meaning</dt><dd>The letter i is a lighthouse. It keeps watch and warns of danger early.</dd></div>
        <div><dt>Demo data</dt><dd>All vendors are made up. A reset deletes every case, and puts the vendors and the fraud list back as they were in the beginning.
          <div className="below"><button onClick={() => setResetting(true)}><RotateCcw size={16} aria-hidden />Reset demo data</button></div></dd></div>
      </dl>
      {resetting && <ResetDialog onClose={() => setResetting(false)} onDone={() => go('/')} />}
    </>
  )
}

function ResetDialog({ onClose, onDone }: { onClose: () => void; onDone: () => void }) {
  const { data } = useLoad<AppStatus>('/api/status')
  const [pin, setPin] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  return (
    <Dialog title="Reset demo data?" onClose={onClose}>
      <p>This deletes every case, email and audit entry, and puts all made-up vendors, original details and the fraud list back as they were. Records you added or changed in the database yourself are lost. It cannot be undone.</p>
      {data?.resetNeedsPin && <label>PIN<input type="password" value={pin} onChange={(e) => setPin(e.target.value)} autoComplete="off" /></label>}
      <ErrorNote>{error}</ErrorNote>
      <button className="danger" disabled={busy} onClick={async () => {
        setBusy(true)
        try { await post('/api/admin/reset', { pin }); onDone() } catch (e) { setError((e as Error).message); setBusy(false) }
      }}>Delete all cases and reset</button>
    </Dialog>
  )
}
