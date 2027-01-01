import { useEffect, useState } from 'react'
import { Link, useLocation } from 'react-router-dom'
import { when } from '../src/api'
import { LIVE, SAVED_AT } from './answers'

/** Stands on top of every page of the saved copy. As soon as the live website answers, it leads to the same page there. */
export function SavedNotice() {
  const { pathname } = useLocation()
  const [live, setLive] = useState(false)
  useEffect(() => {
    let over = false, timer: number | undefined
    // An image loads only when the website itself answers. An error page of the hosting company is none.
    const answers = () => new Promise<boolean>((done) => {
      const picture = new Image()
      picture.onload = () => done(true)
      picture.onerror = () => done(false)
      window.setTimeout(() => done(false), 20000) // a server that is asleep may lose a question
      picture.src = `${LIVE}/brand/sentinel-icon.svg?${Date.now()}`
    })
    const knock = async () => {
      const there = await answers()
      if (over) return
      if (there) setLive(true)
      else timer = window.setTimeout(knock, 10000)
    }
    // While the page itself is loading, a question without an answer would keep the browser busy.
    if (document.readyState === 'complete') knock()
    else window.addEventListener('load', knock, { once: true })
    return () => {
      over = true
      window.clearTimeout(timer)
      window.removeEventListener('load', knock)
    }
  }, [])
  return (
    <p className="notice">This is a saved copy of the website, from {when(SAVED_AT)}. Everything can be opened here, but nothing can be uploaded, sent or decided.{' '}
      {live ? <>The live website is there again: <a href={LIVE + pathname}>open this page there</a></> : 'As soon as the live website answers, a link to it appears here.'}</p>
  )
}

/** In place of "New submission". Nobody reads or checks a paper in the saved copy. */
export function OnlyLive() {
  return (
    <>
      <header className="page"><h1>New submission</h1></header>
      <div className="empty"><h2>This needs the live website</h2><p>Papers are read and checked there. Open a case on the dashboard to see what comes out of it.</p>
        <Link className="button primary" to="/">Go to the dashboard</Link></div>
    </>
  )
}
