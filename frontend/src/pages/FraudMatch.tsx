import { useState } from 'react'
import { Link } from 'react-router-dom'
import { ShieldAlert, ShieldCheck } from 'lucide-react'
import { useLoad, type CaseDetail, type Evidence, type Finding } from '../api'
import { Versus } from '../compare'
import { SafePicture } from '../ui'

/** The lines that say who on the list it is. All others compare one detail. */
const WHO = 'On the fraud list', KIND = 'Why it is there', SINCE = 'Since', REASON = 'What happened'
const said = (f: Finding, source: string) => f.evidence.find((e) => e.source === source && !e.match && !e.listed)?.value
const isSignature = (e: Evidence) => e.source === 'Signature' && e.value === 'On the form' && e.listed === 'On the list'

/** "F-0003, Skarvenik Enterprises LLP", or nothing for any other finding. */
export const listed = (f: Finding) => (f.group === 'FRAUD' ? said(f, WHO) : undefined)

/** Why a submission is flagged: every vendor on the fraud list that it is like, with both sides next to each other. */
export function FraudMatch({ c, matches }: { c: CaseDetail; matches: Finding[] }) {
  const { data: marks, error } = useLoad<Record<string, string>>(matches.some((f) => f.evidence.some(isSignature)) ? `/api/cases/${c.id}/marks` : null)
  const cleared = c.fraud === 'CLEARED', Icon = cleared ? ShieldCheck : ShieldAlert
  return (
    <section className={`alarm ${cleared ? 'cleared' : ''}`}>
      <header><Icon size={20} aria-hidden /><h2 className="grow">{cleared ? 'It was like a vendor on the fraud list' : c.fraud === 'LISTED' ? 'This is a vendor on the fraud list' : 'Like a vendor on the fraud list'}</h2>
        <Link to="/fraud-list">Open the fraud list</Link></header>
      {cleared && <p className="told">{c.decidedBy} compared the two and approved it as somebody else.</p>}
      {matches.map((f) => <Match key={listed(f)} f={f} signature={marks?.signed} waiting={!marks && !error} />)}
      {!cleared && <p className="told">The vendor is not told about this. No email mentions the fraud list.</p>}
    </section>
  )
}

function Match({ f, signature, waiting }: { f: Finding; signature?: string; waiting: boolean }) {
  const who = listed(f)!, code = who.split(',')[0], since = said(f, SINCE), reason = said(f, REASON)
  const rows = f.evidence.filter((e) => e.match || e.listed || ![WHO, KIND, SINCE, REASON].includes(e.source))
  return (
    <article>
      <h3>{who}</h3>
      <p><b>{said(f, KIND)}{since && `, on the list since ${since}`}.</b> {reason}</p>
      <p>{f.explanation}</p>
      <Versus rows={rows} other="On the fraud list" picture={(e) => (isSignature(e) ? [<Picture src={signature} text={waiting ? 'Getting the picture' : 'See the form'} alt="Signature on the form" />,
        <Picture src={`/api/fraud-list/${code}/signature`} text="No longer on the list" alt={`Signature of ${who}`} />] : null)} />
    </article>
  )
}

function Picture({ src, text, alt }: { src?: string; text: string; alt: string }) {
  const [gone, setGone] = useState(false)
  return src && !gone ? <SafePicture className="onform" src={src} alt={alt} onGone={() => setGone(true)} /> : <i>{text}</i>
}
