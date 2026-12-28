import { useState } from 'react'
import { Link } from 'react-router-dom'
import { ShieldAlert, ShieldCheck } from 'lucide-react'
import { useLoad, type CaseDetail, type Evidence, type Finding } from '../api'

/** The lines that say who on the list it is. All others compare one detail. */
const WHO = 'On the fraud list', KIND = 'Why it is there', SINCE = 'Since', REASON = 'What happened'
const said = (f: Finding, source: string) => f.evidence.find((e) => e.source === source && !e.match && !e.listed)?.value
const isSignature = (e: Evidence) => e.source === 'Signature' && e.value === 'On the form' && e.listed === 'On the list'
const hit = (e: Evidence) => e.match === 'SAME' || e.match === 'ALMOST'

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
  const [all, setAll] = useState(false)
  const who = listed(f)!, code = who.split(',')[0], since = said(f, SINCE), reason = said(f, REASON)
  const rows = f.evidence.filter((e) => e.match || e.listed || ![WHO, KIND, SINCE, REASON].includes(e.source)), hits = rows.filter(hit)
  return (
    <article>
      <h3>{who}</h3>
      <p><b>{said(f, KIND)}{since && `, on the list since ${since}`}.</b> {reason}</p>
      <p>{f.explanation}</p>
      <div className="scroll"><table className="versus">
        <thead><tr><th>Detail</th><th>In this submission</th><th>On the fraud list</th><th>Compared</th></tr></thead>
        <tbody>{(all ? rows : hits).map((e, i) => (
          <tr key={i} className={e.match ?? ''}>
            <th scope="row">{e.source}</th>
            {isSignature(e) ? <><td><Picture src={signature} text={waiting ? 'Getting the picture' : 'See the form'} alt="Signature on the form" /></td>
              <td><Picture src={`/api/fraud-list/${code}/signature`} text="No longer on the list" alt={`Signature of ${who}`} /></td></>
              : <><td><Marked text={e.value} other={e.match === 'ALMOST' ? e.listed : undefined} /></td><td><Marked text={e.listed} other={e.match === 'ALMOST' ? e.value : undefined} /></td></>}
            <td>{e.match === 'SAME' ? <b>The same</b> : e.match === 'ALMOST' ? <b>Almost the same</b> : e.match === 'COMMON' ? 'The same, but many vendors have that' : e.match === 'DIFFERENT' ? 'Different' : 'Only on one side'}
              {e.note && <small className="block">{e.note}</small>}</td>
          </tr>))}</tbody>
      </table></div>
      {rows.length > hits.length && <button onClick={() => setAll(!all)}>{all ? 'Show only what is alike' : `Show all ${rows.length} details side by side`}</button>}
    </article>
  )
}

function Picture({ src, text, alt }: { src?: string; text: string; alt: string }) {
  const [gone, setGone] = useState(false)
  return src && !gone ? <img className="onform" src={src} alt={alt} onError={() => setGone(true)} /> : <i>{text}</i>
}

/** A value with the letters marked that the other one does not have. */
function Marked({ text, other }: { text?: string; other?: string }) {
  if (!text) return <i>Nothing</i>
  if (!other) return <>{text}</>
  return <>{apart(text, other).map(([part, differs], i) => (differs ? <mark key={i}>{part}</mark> : part))}</>
}

/** Signs that belong together, such as an Indian letter with its vowel sign, stay together. */
const letters = (s: string) => ('Segmenter' in Intl ? Array.from(new Intl.Segmenter().segment(s), (x) => x.segment) : [...s])

/** For every letter of x, whether y does not have it at this place. */
function differing(x: string[], y: string[]): boolean[] {
  if (x.length * y.length > 250_000) return x.map(() => false)
  // How many letters are the same from here to the end, at most.
  const n = Array.from({ length: x.length + 1 }, () => new Uint16Array(y.length + 1))
  for (let i = x.length - 1; i >= 0; i--) for (let j = y.length - 1; j >= 0; j--) n[i][j] = x[i] === y[j] ? n[i + 1][j + 1] + 1 : Math.max(n[i + 1][j], n[i][j + 1])
  let j = 0
  return x.map((l, i) => {
    while (j < y.length && l !== y[j] && n[i][j + 1] >= n[i + 1][j]) j++
    if (j < y.length && l === y[j]) { j++; return false }
    return true
  })
}

/** How much of two words is the same, from 0 to 1, or 0 when they have little to do with each other. "Rd" goes with "Road", and "M." with "Manohar". */
function alike(a: string[], b: string[]) {
  const same = differing(a, b).filter((d) => !d).length, share = same / Math.max(a.length, b.length, 1)
  return share >= 0.5 ? share : a[0] === b[0] && same === Math.min(a.length, b.length) ? 0.5 : 0
}

/** Cuts a text into parts, each with true if the other one does not have it. Capital letters, spaces and signs do not count. */
function apart(text: string, other: string): [string, boolean][] {
  const parts = text.split(/([\p{L}\p{M}\p{N}]+)/u), small = (s: string) => letters(s).map((l) => l.toLowerCase())
  let theirs = other.split(/[^\p{L}\p{M}\p{N}]+/u).filter(Boolean).map(small)
  // Every second part is a word. One that is there as well is not marked, wherever it stands.
  let mine = parts.map((p, i) => ({ i, word: i % 2 ? small(p) : [] })).filter(({ i, word }) => {
    const at = i % 2 ? theirs.findIndex((t) => t.join('') === word.join('')) : -1
    if (at >= 0) theirs.splice(at, 1)
    return i % 2 === 1 && at < 0
  })
  const marks = new Map<number, boolean[]>()
  const compare = (words: typeof mine, against: string[][]) => {
    const d = differing(words.flatMap((w) => w.word), against.flat())
    for (const w of words) marks.set(w.i, d.splice(0, w.word.length))
  }
  // The rest is compared in one piece if that fits, because a word can be cut in two. If not, each word goes with the one that is most like it.
  const x = mine.flatMap((w) => w.word), y = theirs.flat(), same = differing(x, y).filter((d) => !d).length
  if (same >= 0.9 * Math.min(x.length, y.length) && same >= 0.6 * Math.max(x.length, y.length)) compare(mine, theirs)
  else {
    const pairs = mine.flatMap((m) => theirs.map((t) => ({ m, t, like: alike(m.word, t) }))).filter((p) => p.like > 0).sort((a, b) => b.like - a.like)
    for (const { m, t } of pairs) if (mine.includes(m) && theirs.includes(t)) {
      compare([m], [t])
      mine = mine.filter((w) => w !== m)
      theirs = theirs.filter((w) => w !== t)
    }
    compare(mine, [])
  }
  const out: [string, boolean][] = []
  const add = (part: string, d: boolean) => { const last = out.at(-1); if (last && last[1] === d) last[0] += part; else if (part) out.push([part, d]) }
  parts.forEach((p, i) => { const d = marks.get(i); if (d) letters(p).forEach((l, k) => add(l, d[k])); else add(p, false) })
  return out
}
