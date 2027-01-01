import { useEffect, useState } from 'react'
import { useParams } from 'react-router-dom'
import { Loader } from 'lucide-react'
import { call, useLoad, type Status } from '../api'
import { DropZone, ErrorNote, Logo, sendMore, StatusIcon, ThemeButton, Wait } from '../ui'

interface Info { ref: string; vendorName: string | null; status: Status; needed: string[] }

/** The page a vendor opens from the email. It shows only what they need to send. */
export default function Respond() {
  const { token } = useParams()
  const { data, error, reload } = useLoad<Info>(`/api/respond/${token}`, (d) => (d.status === 'PROCESSING' ? 1000 : null))
  const [problem, setProblem] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [again, setAgain] = useState(false)
  // What was on the page when files were sent. It is out of date from then on.
  const [sent, setSent] = useState<Info | null>(null)
  const waiting = data?.status === 'PENDING'
  useEffect(() => {
    if (!waiting) return
    // Mail and chat programs open links to look at them, but they do not stay. Once a person has the page open, the reminders start counting again.
    const timer = setInterval(() => {
      if (document.visibilityState !== 'visible') return
      clearInterval(timer)
      call(`/api/respond/${token}/seen`, { method: 'POST' }).catch(() => { /* then the next reminder comes a little early */ })
    }, 2000)
    return () => clearInterval(timer)
  }, [waiting, token])
  const send = async (files: File[]) => {
    setBusy(true)
    setProblem(null)
    try { await sendMore(`/api/respond/${token}`, files, setAgain); setSent(data) } catch (e) { setProblem((e as Error).message) }
    // Also after a problem, because meanwhile a colleague may have decided.
    reload()
    setAgain(false)
    setBusy(false)
  }
  return (
    <main className="respond">
      <header><Logo /></header>
      <section>
        {error && !data ? <><h1>{error.startsWith('This link') ? 'This link does not work' : 'This page cannot be opened at the moment'}</h1><p>{error}</p></> : !data ? <Wait>Opening your registration</Wait>
          : busy && again ? <><h1 className="state"><Loader className="spin" aria-hidden />Sending your documents again</h1><p>There was no answer. This page goes on by itself, so please leave it open.</p></>
          : data.status === 'PROCESSING' || busy || data === sent ? <><h1 className="state"><Loader className="spin" aria-hidden />Checking your documents</h1><p>This usually takes less than a minute.</p></>
          : data.status === 'APPROVED' ? <><h1 className="state"><StatusIcon status="APPROVED" size={26} />You are approved</h1><p>Your registration {data.ref} is complete. Nothing more is needed.</p></>
          : data.status === 'REJECTED' ? <><h1 className="state"><StatusIcon status="REJECTED" size={26} />This registration is closed</h1><p>We are not able to go ahead with registration {data.ref}.</p></>
          : data.needed.length === 0 ? <><h1 className="state"><StatusIcon status="PENDING" owner="REVIEWER" size={26} />We are reviewing your registration</h1><p>A colleague is checking some details of {data.ref}. You do not need to do anything now.</p></>
          : <>
              <h1 className="state"><StatusIcon status="PENDING" owner="VENDOR" size={26} />{sent ? 'Thank you. Something is still needed' : 'We need something from you'}</h1>
              <p>{data.vendorName && `${data.vendorName}, `}registration {data.ref}</p>
              <ul className="needed">{data.needed.map((n) => <li key={n}>{n}</li>)}</ul>
              <DropZone onFiles={send} hint="Only send what is listed above." />
            </>}
        <ErrorNote>{waiting && !busy ? problem : null}</ErrorNote>
      </section>
      <footer className="end"><div><ThemeButton /></div></footer>
    </main>
  )
}
