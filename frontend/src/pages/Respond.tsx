import { useState } from 'react'
import { useParams } from 'react-router-dom'
import { Check, Loader } from 'lucide-react'
import { call, useLoad, type Status } from '../api'
import { DropZone, ErrorNote } from '../ui'

interface Info { ref: string; vendorName: string | null; status: Status; needed: string[] }

/** The page a vendor opens from the email. It shows only what they need to send. */
export default function Respond() {
  const { token } = useParams()
  const { data, error, reload } = useLoad<Info>(`/api/respond/${token}`, (d) => (d.status === 'PROCESSING' ? 1000 : null))
  const [problem, setProblem] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [sent, setSent] = useState(false)
  const send = async (files: File[]) => {
    setBusy(true)
    setProblem(null)
    const body = new FormData()
    files.forEach((f) => body.append('files', f))
    try { await call(`/api/respond/${token}`, { method: 'POST', body }); setSent(true); reload() } catch (e) { setProblem((e as Error).message) }
    setBusy(false)
  }
  return (
    <main className="respond">
      <p className="brand"><span className="mark" aria-hidden />Vendor registration</p>
      <section className="card pad">
        {error && !data ? <><h1>This link does not work</h1><p>{error}</p></> : !data ? <p>Opening</p>
          : data.status === 'PROCESSING' || busy ? <><h1><Loader className="spin" aria-hidden /> Checking your documents</h1><p>This usually takes less than a minute.</p></>
          : data.status === 'APPROVED' ? <><h1><Check aria-hidden /> You are approved</h1><p>Your registration {data.ref} is complete. Nothing more is needed.</p></>
          : data.status === 'REJECTED' ? <><h1>This registration is closed</h1><p>We are not able to go ahead with registration {data.ref}.</p></>
          : data.needed.length === 0 ? <><h1>We are reviewing your registration</h1><p>A colleague is checking some details of {data.ref}. You do not need to do anything now.</p></>
          : <>
              <h1>{sent ? 'Thank you. Something is still needed' : 'We need something from you'}</h1>
              <p>{data.vendorName && `${data.vendorName}, `}registration {data.ref}</p>
              <ul className="needed">{data.needed.map((n) => <li key={n}>{n}</li>)}</ul>
              <DropZone onFiles={send} hint="Only send what is listed above. Up to 10 MB each." />
            </>}
        <ErrorNote>{problem}</ErrorNote>
      </section>
    </main>
  )
}
