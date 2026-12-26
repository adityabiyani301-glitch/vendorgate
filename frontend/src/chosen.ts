import { useState } from 'react'

/** A file in the list of a new submission. The turn says with which choice it came in, so new ones can be told from earlier ones. */
export interface Chosen { id: number; file: File; turn: number }
export type Mode = 'one' | 'many' | 'folder'

/** Kept outside the page, so the list is still there after a look at another page. Only a reload of the site empties it. */
const kept = { items: [] as Chosen[], mode: 'one' as Mode, turn: 0, id: 0 }

export const nothingChosen = () => kept.items.length === 0

export function useChosen() {
  const [, redraw] = useState(0)
  const change = (what: Partial<typeof kept>) => { Object.assign(kept, what); redraw((n) => n + 1) }
  return {
    items: kept.items, mode: kept.mode, turn: kept.turn,
    setMode: (mode: Mode) => change({ mode }),
    setItems: (items: Chosen[]) => change({ items }),
    add: (files: File[]) => {
      const turn = kept.turn + 1
      change({ turn, items: [...kept.items, ...files.map((file) => ({ id: ++kept.id, file, turn }))] })
    },
  }
}
