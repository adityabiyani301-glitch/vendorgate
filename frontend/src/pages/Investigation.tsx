import { useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { Check, CircleCheck, CircleMinus, CircleQuestionMark, CircleX, Copy, Info, Loader, SearchCheck } from 'lucide-react'
import { duration, post, useLoad, when, type CaseDetail, type Investigation as One, type Source } from '../api'
import { ErrorNote, useReviewer } from '../ui'

const works = (i?: One) => i?.status === 'QUEUED' || i?.status === 'RUNNING'
const KINDS = [['MATCHES', 'What matches', CircleCheck, 'ok'], ['DOES_NOT_MATCH', 'What does not match', CircleX, 'bad'], ['UNCLEAR', 'What is unclear', CircleQuestionMark, 'person']] as const

/**
 * AI looks around for the person who has to decide. It only finds things out: the buttons for the decision stand below,
 * and nothing in here changes the case. Every text of the AI is shown as plain text.
 */
export function Investigation({ c }: { c: CaseDetail }) {
  const { data, error, reload } = useLoad<{ ready: boolean; why: string | null; list: One[] }>(`/api/cases/${c.id}/investigations`, (d) => (works(d.list[0]) ? 1000 : null))
  const [name] = useReviewer()
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState<string | null>(null)
  const box = useRef<HTMLElement>(null)
  const can = c.status === 'PENDING' && c.owner === 'REVIEWER'
  if (!data) return error && can ? <ErrorNote>{error}</ErrorNote> : null
  const [last, ...older] = data.list, working = works(last)
  if (!can && !last) return null

  const start = async () => {
    setBusy(true)
    setProblem(null)
    // The button goes away. Without this, somebody with a keyboard would start again at the top of the page.
    try { await post(`/api/cases/${c.id}/investigations`, { run: c.runs[0].id, reviewer: name || 'Reviewer' }); box.current?.focus({ preventScroll: true }) } catch (e) { setProblem((e as Error).message) }
    setBusy(false)
    reload()
  }
  return (
    <section ref={box} tabIndex={-1} className="card pad agent" aria-labelledby="agent">
      <h2 id="agent"><SearchCheck size={19} aria-hidden />Case Investigator</h2>
      <p className="hidden" aria-live="polite">{last && (working ? doing(last) : `The investigation has ended. ${last.report?.summary ?? ''}`)}</p>
      {!last && <p className="soft">AI looks through the papers, our records and earlier cases, and writes down what it finds. It cannot approve, reject or write to the vendor.</p>}
      {last && !last.newest && !working && <p className="notice">The case has changed since this investigation.</p>}
      {last && (working ? (
        <>
          <Steps of={last} />
          <p className="soft small">It usually takes less than a minute and a half.</p>
        </>) : <Result i={last} />)}
      {can && !working && (
        <div className="row"><button className={last ? '' : 'primary'} disabled={busy || !data.ready} onClick={start}>{!last ? 'Investigate this case' : last.status === 'FAILED' ? 'Try again' : 'Investigate again'}</button>
          {data.why && <span className="soft small">{data.why}.</span>}</div>)}
      <ErrorNote>{problem ?? error}</ErrorNote>
      {older.length > 0 && (
        <details><summary>{older.length} older investigation{older.length === 1 ? '' : 's'}</summary>
          {older.map((i) => <details key={i.id} className="old"><summary>{when(i.createdAt)}, started by {i.startedBy}</summary>{!i.newest && <p className="soft small">The case has changed since this investigation.</p>}<Result i={i} /></details>)}
        </details>)}
    </section>
  )
}

/** What it is busy with, as far as anybody can know. */
const doing = (i: One) => i.status === 'QUEUED' ? 'Waiting for its turn' : i.steps.length === 0 ? 'Opening the case' : i.steps.length > 8 ? 'Writing down what it has found' : 'Thinking about what to do next'

function Steps({ of: i }: { of: One }) {
  return (
    <ol className="steps">
      {i.steps.map((s) => (
        <li key={s.number}><span title={s.ok ? 'Done' : 'Not done'}>{s.ok ? <Check size={17} className="ok" aria-label="Done" /> : <CircleMinus size={17} className="soft" aria-label="Not done" />}</span>
          <div><b>{s.title}</b>{s.reason && <p className="soft small">Why: {s.reason}</p>}<p>{s.result}</p></div></li>))}
      {works(i) && <li><Loader size={17} className="link spin" aria-hidden /><div><b>{doing(i)}</b></div></li>}
    </ol>)
}

function Result({ i }: { i: One }) {
  const lookups = Math.max(0, i.steps.length - 1), r = i.report
  const how = `${lookups} lookup${lookups === 1 ? '' : 's'} in ${duration(i.startedAt ?? i.createdAt, i.finishedAt) || 'no time'}${i.model ? ` with ${i.model}` : ''}, started by ${i.startedBy}, ${when(i.createdAt)}.`
  if (!r) {
    return (
      <>
        <p>{i.status === 'PARTIAL' ? 'AI could not write the report. These are the facts it had found.' : 'The investigation did not work.'} <span className="soft">{i.problem && `The reason: ${i.problem}.`}</span></p>
        {i.status === 'PARTIAL' ? <Steps of={i} /> : lookups > 0 && <details><summary>How far it got</summary><Steps of={i} /></details>}
        {i.status === 'PARTIAL' && <p className="soft small">{how}</p>}
      </>)
  }
  return (
    <>
      <p><span className="badge note"><Info size={15} aria-hidden />AI suggestion. A person decides.</span></p>
      {r.summary && <p className="sum">{r.summary}</p>}
      {KINDS.map(([kind, title, Icon, cls]) => {
        const some = r.findings.filter((f) => f.kind === kind)
        return some.length > 0 && (
          <div key={kind} className="kind"><h3><Icon size={17} className={cls} aria-hidden />{title}</h3>
            <ul>{some.map((f, n) => <li key={n}>{f.text}<Sources ids={f.sources} all={i.sources} /></li>)}</ul></div>)
      })}
      {r.nextStep && <div className="kind"><h3>Suggested next step</h3><p>{r.nextStep}</p></div>}
      {r.vendorQuestion && <div className="kind"><h3>Question you could ask the vendor</h3><p>{r.vendorQuestion}</p><CopyButton text={r.vendorQuestion} /></div>}
      {r.leftOut && <p className="soft small">{r.leftOut === 'TOO_MUCH' ? 'The question was left out, because it would have told the vendor too much.' : 'The question for the vendor was left out, because it named a number that is not in the papers.'}</p>}
      {i.removed > 0 && <p className="soft small">{i.removed} point{i.removed === 1 ? ' was' : 's were'} left out, because no source supported {i.removed === 1 ? 'it' : 'them'}.</p>}
      <details><summary>How it got there</summary><p className="soft small">{how}</p><Steps of={i} /></details>
    </>)
}

/** Where a finding comes from. A page of a file opens in a new tab, everything else is on this website. */
function Sources({ ids, all }: { ids: string[]; all: Source[] }) {
  const some = all.filter((s) => ids.includes(s.id))
  return (
    <small className="from">{some.map((s) => s.link?.startsWith('/api/') ? <a key={s.id} href={s.link} target="_blank" rel="noreferrer">{s.label}</a>
      : s.link ? <Link key={s.id} to={s.link}>{s.label}</Link> : <span key={s.id}>{s.label}</span>)}</small>)
}

function CopyButton({ text }: { text: string }) {
  const [word, setWord] = useState('Copy question')
  const copy = async () => {
    // Some browsers only allow it on a secure address.
    try { await navigator.clipboard.writeText(text); setWord('Copied') } catch { setWord('Copying is not allowed here. Mark the text instead') }
    setTimeout(() => setWord('Copy question'), 3000)
  }
  return <button onClick={copy}>{word === 'Copied' ? <Check size={16} aria-hidden /> : <Copy size={16} aria-hidden />}<span aria-live="polite">{word}</span></button>
}
