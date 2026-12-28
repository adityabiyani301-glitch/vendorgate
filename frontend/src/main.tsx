import { Component, StrictMode, useEffect, useRef, useState, type ReactNode } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter, Link, NavLink, Outlet, Route, Routes, useLocation, useNavigationType } from 'react-router-dom'
import { BookOpenCheck, Building2, Info, LayoutDashboard, Mail, Menu, ScanEye, ShieldAlert, Upload, X } from 'lucide-react'
import { howLong, useLoad, type AppStatus } from './api'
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
import './styles.css'

/** After an update, a page that was left open loads the new website by itself. Not while someone is typing or uploading. */
function useFreshSite() {
  const { data } = useLoad<{ started: string }>('/api/version', () => 10000)
  const first = useRef<string | null>(null)
  const { pathname } = useLocation()
  useEffect(() => {
    if (!data) return
    first.current ??= data.started
    if (first.current !== data.started && nothingChosen() && !pathname.startsWith('/new') && !pathname.startsWith('/cases/')) window.location.reload()
  }, [data, pathname])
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

const TAGLINE = 'Every vendor checked before approval.'

/** The first letters give the name. */
function About() {
  return (
    <footer id="about" className="card pad about">
      <h2>About Sentinel</h2>
      <p>Vendor Onboarding. {TAGLINE}</p>
      <dl>
        <div><dt>Full form</dt><dd><b>S</b>ubmission <b>E</b>valuation with <b>N</b>ame, <b>T</b>ax and <b>I</b>dentity checks, <b>N</b>otification, <b>E</b>scalation and <b>L</b>ogging.</dd></div>
        <div><dt>Logo meaning</dt><dd>The letter i is a lighthouse. It keeps watch and warns of danger early.</dd></div>
      </dl>
    </footer>
  )
}

function Shell() {
  useFreshSite()
  const { pathname } = useLocation()
  const how = useNavigationType()
  // Only on a phone, where the pages are behind a button.
  const [open, setOpen] = useState(false)
  useEffect(() => {
    setOpen(false)
    // A page that was chosen begins at its top, also when the last one was read down to "About". Going back is up to the browser.
    if (how !== 'POP') window.scrollTo(0, 0)
  }, [pathname])
  const { data } = useLoad<AppStatus>('/api/status', () => 10000)
  const items = [
    ['/', 'Dashboard', LayoutDashboard], ['/new', 'New submission', Upload],
    ['/vendors', 'Vendors', Building2], ['/fraud-list', 'Fraud list', ShieldAlert], ['/mailboxes', 'Mailboxes', Mail], ['/rules', 'How it decides', BookOpenCheck],
  ] as const
  return (
    <div className="shell">
      <header className="top">
        <Link to="/" className="home"><Logo /></Link>
        <p className="tagline">{TAGLINE}</p>
        <button type="button" className="menu" aria-expanded={open} aria-controls="pages" onClick={() => setOpen(!open)}>{open ? <X size={18} aria-hidden /> : <Menu size={18} aria-hidden />}<span>Menu</span></button>
        <nav id="pages" aria-label="Main" className={open ? 'open' : ''}>
          {items.map(([to, label, Icon]) => (
            <NavLink key={to} to={to} end onClick={() => setOpen(false)}><Icon size={18} aria-hidden /><span>{label}</span></NavLink>
          ))}
          <a href="#about" onClick={() => setOpen(false)}><Info size={18} aria-hidden /><span>About</span></a>
        </nav>
        <ThemeButton />
        {data && (
          <div className="services">
            <p><ScanEye size={15} aria-hidden />{data.aiReady ? `AI reading on: ${data.aiUsedToday} of ${data.aiDailyLimit} used today` : 'AI reading off: scans go to a person'}</p>
            <p><Mail size={15} aria-hidden /><span>{data.emailReady ? 'Every email goes to the synthetic mailboxes and a copy to your real inbox' : 'Emails go to the synthetic mailboxes'}
              {data.reminderMinutes > 0 && `. Reminder after ${howLong(data.reminderMinutes)} without an answer`}</span></p>
          </div>
        )}
      </header>
      <main><Safe key={pathname}><Outlet /></Safe><About /></main>
    </div>
  )
}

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
          <Route path="*" element={<div className="empty"><h1>Page not found</h1><Link to="/">Go to the dashboard</Link></div>} />
        </Route>
      </Routes>
    </BrowserRouter>
  </StrictMode>,
)
