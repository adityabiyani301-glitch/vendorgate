import { StrictMode, useEffect, useRef } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter, Link, NavLink, Outlet, Route, Routes, useLocation } from 'react-router-dom'
import { BookOpenCheck, Building2, LayoutDashboard, Mail, ScanEye, Upload } from 'lucide-react'
import { howLong, useLoad, type AppStatus } from './api'
import { nothingChosen } from './chosen'
import Dashboard from './pages/Dashboard'
import NewSubmission from './pages/NewSubmission'
import CasePage from './pages/CasePage'
import Vendors from './pages/Vendors'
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

function Shell() {
  useFreshSite()
  const { data } = useLoad<AppStatus>('/api/status', () => 10000)
  const items = [
    ['/', 'Dashboard', LayoutDashboard], ['/new', 'New submission', Upload],
    ['/vendors', 'Vendors', Building2], ['/mailboxes', 'Mailboxes', Mail], ['/rules', 'How it decides', BookOpenCheck],
  ] as const
  return (
    <div className="shell">
      <nav aria-label="Main">
        <Link to="/" className="brand"><span className="mark" aria-hidden />VendorGate</Link>
        {items.map(([to, label, Icon]) => (
          <NavLink key={to} to={to} end><Icon size={18} aria-hidden /><span>{label}</span></NavLink>
        ))}
        {data && (
          <div className="services">
            <p><ScanEye size={15} aria-hidden />{data.aiReady ? `AI reading on: ${data.aiUsedToday} of ${data.aiDailyLimit} used today` : 'AI reading off: scans go to a person'}</p>
            <p><Mail size={15} aria-hidden /><span>{data.emailReady ? 'Every email goes to the synthetic mailboxes and a copy to your real inbox' : 'Emails go to the synthetic mailboxes'}
              {data.reminderMinutes > 0 && `. Reminder after ${howLong(data.reminderMinutes)} without an answer`}</span></p>
          </div>
        )}
      </nav>
      <main><Outlet /></main>
    </div>
  )
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <BrowserRouter>
      <Routes>
        <Route path="/respond/:token" element={<Respond />} />
        <Route element={<Shell />}>
          <Route path="/" element={<Dashboard />} />
          <Route path="/new" element={<NewSubmission />} />
          <Route path="/cases/:id" element={<CasePage />} />
          <Route path="/vendors" element={<Vendors />} />
          <Route path="/mailboxes" element={<Mailboxes />} />
          <Route path="/rules" element={<Rules />} />
          <Route path="*" element={<div className="empty"><h1>Page not found</h1><Link to="/">Go to the dashboard</Link></div>} />
        </Route>
      </Routes>
    </BrowserRouter>
  </StrictMode>,
)
