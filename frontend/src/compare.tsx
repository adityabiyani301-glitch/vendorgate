import { useState, type ReactNode } from 'react'
import type { Evidence } from './api'

const hit = (e: Evidence) => e.match === 'SAME' || e.match === 'ALMOST'

/**
 * Two sides next to each other, one detail in each row. First only what is alike, and all of it on a click.
 *
 * @param other what stands above the second side
 * @param picture for a detail that is a picture on both sides, or nothing for any other
 */
export function Versus({ rows, other, picture }: { rows: Evidence[]; other: string; picture?: (e: Evidence) => [ReactNode, ReactNode] | null }) {
  const [all, setAll] = useState(false)
  const hits = rows.filter(hit), side = (e: Evidence): [ReactNode, ReactNode] => picture?.(e)
    ?? [<Marked text={e.value} other={e.match === 'ALMOST' ? e.listed : undefined} />, <Marked text={e.listed} other={e.match === 'ALMOST' ? e.value : undefined} />]
  return (
    <>
      {(all || hits.length > 0) && <div className="scroll"><table className="versus">
        <thead><tr><th>Detail</th><th>In this submission</th><th>{other}</th><th>Compared</th></tr></thead>
        <tbody>{(all ? rows : hits).map((e, i) => {
          const [mine, theirs] = side(e)
          return (
            <tr key={i} className={e.match ?? ''}>
              <th scope="row">{e.source}</th>
              <td data-side="In this submission">{mine}</td><td data-side={other}>{theirs}</td>
              <td>{e.match === 'SAME' ? <b>The same</b> : e.match === 'ALMOST' ? <b>Almost the same</b> : e.match === 'COMMON' ? 'The same, but many vendors have that' : e.match === 'DIFFERENT' ? 'Different' : 'Only on one side'}
                {e.note && <small className="block">{e.note}</small>}</td>
            </tr>)
        })}</tbody>
      </table></div>}
      {rows.length > hits.length && <button onClick={() => setAll(!all)}>{all ? 'Show only what is alike' : `Show all ${rows.length} details side by side`}</button>}
    </>
  )
}

/** Up to this share of the letters may differ. Beyond that, two values have nothing to do with each other, and marks would say nothing. */
const MOST = 0.5
/** True when two values are nearly the same, so it helps to see the letters that differ. */
export function nearly(a: string, b: string) {
  const parts = apart(a, b), length = (p: [string, boolean][]) => p.reduce((n, [t]) => n + t.trim().length, 0)
  return a !== b && length(parts.filter(([, d]) => d)) <= MOST * length(parts)
}

/** A value with the letters marked that the other one does not have. */
export function Marked({ text, other }: { text?: string; other?: string }) {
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
