import { Component, StrictMode, useEffect, useRef, useState, type ReactNode } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter, Link, NavLink, Outlet, Route, Routes, useLocation, useNavigationType } from 'react-router-dom'
import { BookOpenCheck, Building2, Info, LayoutDashboard, Mail, Menu, ScanEye, ShieldAlert, Upload, X } from 'lucide-react'
import { useLoad, type AppStatus } from './api'
import { nothingChosen } from './chosen'
import { Logo, ThemeButton } from './ui'
import Dashboard from './pages/Dashboard'
import NewSubmission from './pages/NewSubmission'
import CasePage from './pages/CasePage'
import Vendors from './pages/Vendors'
import FraudList from './pages/FraudList'
import Mailboxes from './pages/Mailboxes'
import Rules from './pages/Rules'
import Respond from './pages/Respond'
import About from './pages/About'
import './styles.css'

/** After so many milliseconds without an answer, a visitor is shown the way to the other copy of this website. */
const SILENT = 20000

/**
 * After an update, a page that was left open loads the new website by itself. Not while someone is typing or uploading.
 * `late` is true while the server takes long to answer even this, so it is asleep or very busy. `gone` is true when it has not
 * answered for a while, whatever the reason.
 */
function useFreshSite() {
  const { data, late, error } = useLoad<{ started: string }>('/api/version', () => 10000, true)
  const silent = late || error !== null
  const [gone, setGone] = useState(false)
  useEffect(() => {
    if (!silent) return setGone(false)
    const timer = window.setTimeout(() => setGone(true), SILENT)
    return () => window.clearTimeout(timer)
  }, [silent])
  const first = useRef<string | null>(null)
  const { pathname } = useLocation()
  useEffect(() => {
    if (!data) return
    first.current ??= data.started
    if (first.current !== data.started && nothingChosen() && !pathname.startsWith('/new') && !pathname.startsWith('/cases/')) window.location.reload()
  }, [data, pathname])
  return { late, gone }
}

/** Without this, one mistake on a page leaves nothing but a white screen. */
class Safe extends Component<{ children: ReactNode }, { broken: boolean }> {
  state = { broken: false }
  static getDerivedStateFromError() {
    return { broken: true }
  }
  render() {
    return !this.state.broken ? this.props.children : (
      <div className="empty"><h1>This page could not be shown</h1><p>Nothing is lost. Load the page again, or open another one.</p>
        <button className="primary" onClick={() => window.location.reload()}>Load again</button></div>
    )
  }
}

function Shell() {
  const { late, gone } = useFreshSite()
  const { pathname } = useLocation()
  const how = useNavigationType()
  // Only on a phone, where the pages are behind a button.
  const [open, setOpen] = useState(false)
  useEffect(() => {
    setOpen(false)
    // A page that was chosen begins at its top, also when the last one was read to its end. Going back is up to the browser.
    if (how !== 'POP') window.scrollTo(0, 0)
  }, [pathname])
  const { data } = useLoad<AppStatus>('/api/status', () => 10000)
  const items = [
    ['/', 'Dashboard', LayoutDashboard], ['/new', 'New submission', Upload],
    ['/vendors', 'Vendors', Building2], ['/fraud-list', 'Fraud list', ShieldAlert], ['/mailboxes', 'Mailboxes', Mail], ['/rules', 'How it decides', BookOpenCheck],
    ['/about', 'About', Info],
  ] as const
  return (
    <div className="shell">
      <header className="top">
        <Link to="/" className="home" onClick={() => setOpen(false)}><Logo /></Link>
        <button type="button" className="menu" aria-expanded={open} aria-controls="menu" onClick={() => setOpen(!open)}>{open ? <X size={18} aria-hidden /> : <Menu size={18} aria-hidden />}Menu</button>
        <div id="menu" className={open ? 'drawer open' : 'drawer'}>
          <nav aria-label="Main">
            {items.map(([to, label, Icon]) => (
              // A case is opened from the dashboard, so that stays marked.
              <NavLink key={to} to={to} end className={({ isActive }) => (isActive || (to === '/' && pathname.startsWith('/cases/')) ? 'active' : '')} onClick={() => setOpen(false)}><Icon size={18} aria-hidden />{label}</NavLink>
            ))}
          </nav>
          <div className="end">
            {data && <p><ScanEye size={18} aria-hidden />{data.aiReady ? `AI reading on: ${data.aiUsedToday} of ${data.aiDailyLimit} used today` : data.aiResting ? 'AI reading rests until tomorrow: scans go to a person' : 'AI reading off: scans go to a person'}</p>}
            <div><ThemeButton /></div>
          </div>
        </div>
      </header>
      <main>
        <div role="status">
          {gone && data?.otherHome && navigator.onLine
            ? <p className="notice">This server does not answer at the moment. A second one runs the same website with the same cases. <a href={data.otherHome + pathname}>Open this page there</a></p>
            : late && <p className="notice">The server has not answered yet. If it was asleep, it needs about a minute to start. This page goes on by itself.</p>}
          {data?.onReserve && <p className="notice">The main database is away at the moment. This is its reserve, so some cases can be missing here. They come back by themselves.</p>}
        </div>
        <Safe key={pathname}><Outlet /></Safe></main>
    </div>
  )
}

// A file that is dropped beside its box would open in the browser, on a page of its own or even in place of this one.
for (const sign of ['dragover', 'drop'] as const) addEventListener(sign, (e) => {
  if (e.defaultPrevented || !e.dataTransfer?.types.includes('Files')) return
  e.preventDefault()
  e.dataTransfer.dropEffect = 'none'
})

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <BrowserRouter>
      <Routes>
        <Route path="/respond/:token" element={<Safe><Respond /></Safe>} />
        <Route element={<Shell />}>
          <Route path="/" element={<Dashboard />} />
          <Route path="/new" element={<NewSubmission />} />
          <Route path="/cases/:id" element={<CasePage />} />
          <Route path="/vendors" element={<Vendors />} />
          <Route path="/fraud-list" element={<FraudList />} />
          <Route path="/mailboxes" element={<Mailboxes />} />
          <Route path="/rules" element={<Rules />} />
          <Route path="/about" element={<About />} />
          <Route path="*" element={<div className="empty"><h1>Page not found</h1><Link to="/">Go to the dashboard</Link></div>} />
        </Route>
      </Routes>
    </BrowserRouter>
  </StrictMode>,
)
