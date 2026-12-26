// Draws the forms and papers as web pages. Every design has its own layout, fonts and colours.
import { COUNTRIES, FIELDS_ABROAD, FIELDS_INDIA, WORDS } from './words.mjs'
import { digits } from './numbers.mjs'

const esc = (s) => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;')
const groups = (s, n) => s.replace(new RegExp(`(.{${n}})(?=.)`, 'g'), '$1 ')
const COLORS = ['#1d4e79', '#7a2e39', '#2f5d3a', '#5b3b7a', '#8a4b08', '#245e63', '#3d3d5c', '#6b2f5b']
const color = (x) => COLORS[x.n % COLORS.length]
const ENTITY = { 'Private Limited': 0, 'Public Limited': 1, 'LLP / Partnership': 2, 'Sole Proprietor': 3 }

const FONT = { zh: "'Microsoft YaHei','SimSun',sans-serif", hi: "'Nirmala UI',sans-serif" }
export const CSS = `
@page{margin:0}*{box-sizing:border-box}body{margin:0;background:#fff}
.page{position:relative;width:794px;height:1122px;padding:48px 54px;overflow:hidden;page-break-after:always;color:#1c1c1c;font:14px/1.4 'Segoe UI',sans-serif;background:#fff}
.page.wide{width:1122px;height:793px;padding:30px 36px}
.page:lang(zh){font-family:${FONT.zh}}.page:lang(hi){font-family:${FONT.hi}}
.note{position:absolute;left:0;right:0;bottom:14px;text-align:center;font-size:9.5px;color:#888}
h1{margin:0 0 6px;font-size:25px;line-height:1.25}h2{margin:18px 0 8px;font-size:15px}p{margin:6px 0}table{border-collapse:collapse;width:100%}
.end{display:flex;gap:40px;margin-top:22px}.end>div{flex:1}.space{height:84px;position:relative}.space svg{position:absolute;left:14px;bottom:2px}.line{border-top:1px solid #333;padding-top:4px;font-size:12px}
.k small{display:block;color:#888;font-size:10px;font-weight:400}`

// ------------------------------------------------------------- pen and stamp

/** A line that swings like a signature. Different for every business. */
function signature(x) {
  const d = digits('sign' + x.slug, 60), at = (i) => +d[i]
  let path = `M 6 ${38 + at(0)}`, px = 6
  for (let i = 0; i < 8; i++) {
    const w = 14 + at(i * 4 + 1) * 1.6, up = 8 + at(i * 4 + 2) * 2.2, down = 44 + at(i * 4 + 3) * 2
    path += ` C ${px + w * 0.2} ${up}, ${px + w * 0.9} ${up - 4}, ${px + w * 0.6} ${down} S ${px + w * 1.1} ${20 + at(i * 4 + 4) * 3}, ${px + w} ${36 + at(i) * 1.2}`
    px += w
  }
  return `<svg width="215" height="78" viewBox="0 0 215 78"><path d="${path} q 20 14 34 -10" fill="none" stroke="${x.n % 3 ? '#1a2f86' : '#161616'}" stroke-width="${1.7 + (x.n % 3) * 0.4}" stroke-linecap="round"/></svg>`
}

function stamp(x) {
  const name = x.v.legalName.split(' / ').at(-1), native = x.v.legalName.split(' / ')[0], turn = (x.n % 5) * 3 - 6
  if (x.c === 'CN') {
    const chars = [...native], r = 33
    const ring = chars.map((c, i) => { const a = (-125 + (250 * i) / (chars.length - 1)) * Math.PI / 180; return `<text x="${45 + r * Math.sin(a)}" y="${45 - r * Math.cos(a)}" transform="rotate(${a * 180 / Math.PI} ${45 + r * Math.sin(a)} ${45 - r * Math.cos(a)})" text-anchor="middle" dominant-baseline="central" font-size="10.5">${c}</text>` }).join('')
    return `<svg width="92" height="92" viewBox="0 0 90 90" style="transform:rotate(${turn}deg)" fill="#c3272b" font-family="SimSun"><circle cx="45" cy="45" r="42" fill="none" stroke="#c3272b" stroke-width="2.4"/>${ring}<text x="45" y="49" text-anchor="middle" font-size="12">公章</text></svg>`
  }
  if (x.n % 2 || x.c === 'HI') return `<div style="position:absolute;left:18px;bottom:8px;transform:rotate(${turn}deg);border:2.5px double #3a3f9e;color:#3a3f9e;padding:6px 12px;font-size:12px;font-weight:600;max-width:210px;text-align:center;opacity:.85">${esc(native)}</div>`
  return `<svg width="92" height="92" viewBox="0 0 90 90" style="transform:rotate(${turn}deg)" fill="#5a2c86"><circle cx="45" cy="45" r="42" fill="none" stroke="#5a2c86" stroke-width="2"/><circle cx="45" cy="45" r="26" fill="none" stroke="#5a2c86"/><path id="r${x.n}" d="M 45 78 a 33 33 0 1 1 0.1 0" fill="none"/><text font-size="8.6" font-weight="700"><textPath href="#r${x.n}" startOffset="2%" textLength="196">${esc(name.toUpperCase())} ·</textPath></text><text x="45" y="49" text-anchor="middle" font-size="10">${x.n + 100}</text></svg>`
}

const signSpace = (x) => `<div class="space">${x.signed ? signature(x) : ''}</div>`, stampSpace = (x) => `<div class="space">${x.stamped ? stamp(x) : ''}</div>`
const ending = (x) => `<div class="end"><div>${signSpace(x)}<div class="line">${x.words.signature}</div></div><div>${stampSpace(x)}<div class="line">${x.words.stamp}</div></div></div>`
const box = (on, x) => {
  const mark = x.n % 3 === 0 ? 'M3 3 L11 11 M11 3 L3 11' : x.n % 3 === 1 ? 'M2 7 L6 11 L12 2' : 'M2 2 H12 V12 H2 Z'
  return `<svg width="14" height="14" viewBox="0 0 14 14" style="vertical-align:-2px"><rect x=".7" y=".7" width="12.6" height="12.6" fill="#fff" stroke="#333"/>${on ? `<path d="${mark}" stroke="#111" stroke-width="2" fill="${x.n % 3 === 2 ? '#111' : 'none'}"/>` : ''}</svg>`
}
const choice = (x, options, chosen) => options.map((o, i) => `<span style="white-space:nowrap;margin-right:16px">${box(i === chosen, x)} ${esc(o)}</span>`).join(' ')
const declared = (x) => `<p style="margin-top:16px">${box(x.declared, x)} ${x.words.declaration}</p>`

// --------------------------------------------------------- what the form says

const hindi = (s) => s.replace(/\d/g, (d) => '०१२३४५६७८९'[d])
export function label(x, k) {
  if (k === 'taxNumber') return x.country.tax
  if (k === 'bankCode') return x.country.code
  if (k === 'accountNumber' && x.country.account) return x.country.account
  if (k === 'accountNumber' && (x.c === 'DE' || x.c === 'FR' || x.c === 'ES' || x.c === 'IT')) return 'IBAN'
  return x.words[k]
}

/** How numbers are usually written in that country. */
export function pretty(x, k, v) {
  if (v == null) return ''
  if (k === 'accountNumber') return /^[A-Z]{2}\d{2}/.test(v) ? groups(v, 4) : x.c === 'CN' ? groups(v, 4) : v
  if (k === 'taxNumber' && x.c === 'US') return v.slice(0, 2) + '-' + v.slice(2)
  if (k === 'taxNumber' && /^FR/.test(v)) return `${v.slice(0, 2)} ${v.slice(2, 4)} ${v.slice(4, 7)} ${v.slice(7, 10)} ${v.slice(10)}`
  if (k === 'taxNumber' && x.c === 'FR') return groups(v, 3)
  if (k === 'taxNumber' && x.c === 'UK') return `GB ${v.slice(2, 5)} ${v.slice(5, 9)} ${v.slice(9)}`
  if (k === 'bankCode' && x.c === 'UK') return `${v.slice(0, 2)}-${v.slice(2, 4)}-${v.slice(4)}`
  if (k === 'country') return x.country.own
  if (k === 'state') return x.v.ownState
  return v
}

function rows(x) {
  const w = x.words
  return (x.india ? FIELDS_INDIA : FIELDS_ABROAD).filter((k) => k !== 'tradeName' && k !== 'date').map((k) => {
    let value = esc(pretty(x, k, x.form[k]))
    if (x.form.ownDigits && (k === 'accountNumber' || k === 'phone')) value = hindi(value)
    if (k === 'requestType') value = choice(x, w.kinds, x.kind)
    if (k === 'msme') value = choice(x, [w.yes, w.no], x.form.msme === 'Yes' ? 0 : 1)
    if (k === 'entityType' && x.india) value = choice(x, w.entities, ENTITY[x.form.entityType])
    return { k, label: label(x, k), english: WORDS.en[k] ?? (k === 'taxNumber' ? 'Tax number' : k === 'bankCode' ? 'Bank code' : k), value, ticks: value.includes('<svg') }
  })
}
const part = (all, keys) => all.filter((r) => keys.includes(r.k))
const COMPANY = ['requestType', 'legalName', 'entityType', 'address', 'country', 'state', 'taxNumber', 'pan', 'gstin', 'msme'], CONTACT = ['contactName', 'email', 'phone'], MONEY = ['bankName', 'accountHolder', 'accountNumber', 'bankCode', 'ifsc']
const sections = (x) => { const r = rows(x); return [COMPANY, CONTACT, MONEY].map((keys, i) => [x.words.sections[i], part(r, keys)]) }

export const buyer = 'Sample Buyer India Pvt. Ltd.'
const page = (x, body, style = '', cls = '') => `<section class="page ${cls}" lang="${x.country.lang}" style="${style}">${body}<div class="note">${x.words.sample}${x.country.lang === 'en' ? '' : ' · ' + WORDS.en.sample}</div></section>`

// ------------------------------------------------------------- form designs

const FORMS = {
  table: (x) => page(x, `<h1 style="text-align:center">${x.words.title}</h1><p style="text-align:center;color:#555">${buyer}</p>
    <table style="margin-top:14px">${rows(x).map((r, i) => `<tr><td style="border:1px solid #444;width:34px;text-align:center;color:#666">${i + 1}</td><td class="k" style="border:1px solid #444;padding:8px 10px;width:215px;background:#eee;font-weight:600">${r.label}</td><td style="border:1px solid #444;padding:8px 10px">${r.value || '&nbsp;'}</td></tr>`).join('')}</table>
    ${declared(x)}<p>${x.words.date}: ${x.form.date}</p>${ending(x)}`),

  cards: (x) => page(x, `<div style="background:${color(x)};color:#fff;margin:-48px -54px 20px;padding:32px 54px"><h1>${x.words.title}</h1><div style="opacity:.85">${x.words.intro}</div></div>
    ${sections(x).map(([t, r]) => `<div style="border:1px solid #dcdfe6;border-radius:12px;padding:12px 18px 14px;margin-bottom:14px"><b style="color:${color(x)}">${t}</b><div style="display:grid;grid-template-columns:1fr 1fr;gap:10px 26px;margin-top:8px">${r.map((f) => `<div style="${f.ticks || f.k === 'address' || f.k === 'legalName' ? 'grid-column:1/-1' : ''}"><div style="font-size:11px;color:#777">${f.label}</div><div style="font-size:14.5px;font-weight:600;min-height:20px">${f.value}</div></div>`).join('')}</div></div>`).join('')}
    ${declared(x)}<p>${x.words.date}: ${x.form.date}</p>${ending(x)}`),

  comb: (x) => {
    const cells = (s) => `<span style="display:inline-flex;flex-wrap:wrap;gap:2px 0">${[...s].map((c) => c === ' ' ? '<i style="width:7px"></i>' : `<i style="display:inline-block;width:17px;height:23px;border:1px solid #7a8aa0;margin-left:-1px;text-align:center;font:16px/21px Consolas,monospace">${c}</i>`).join('')}</span>`
    return page(x, `<div style="border-bottom:3px solid ${color(x)};padding-bottom:8px;margin-bottom:12px"><h1>${x.words.title}</h1>${x.words.intro}</div>
    ${rows(x).map((r) => `<div style="margin:0 0 9px"><div style="font-size:11px;color:${color(x)};font-weight:700">${r.label}</div>${r.ticks ? r.value : ['legalName', 'accountHolder', 'taxNumber', 'pan', 'gstin', 'accountNumber', 'bankCode', 'ifsc'].includes(r.k) ? cells(r.value.replace('&amp;', '&').toUpperCase()) : `<div style="border:1px solid #7a8aa0;padding:3px 7px;min-height:27px">${r.value}</div>`}</div>`).join('')}
    ${declared(x)}<div style="margin-top:-8px"><p>${x.words.date}: ${x.form.date}</p>${ending(x)}</div>`)
  },

  letter: (x) => page(x, LETTERS[x.c](x, Object.fromEntries(rows(x).map((r) => [r.k, r.value]))), `font:15.5px/1.65 Georgia,serif;padding:70px 84px`),

  hand: (x) => {
    const pen = ["'Segoe Print'", "'Ink Free'", "'Segoe Script'"][x.n % 3], ink = x.n % 2 ? '#1b2f8a' : '#222'
    return page(x, `<h1 style="font-family:Georgia">${x.words.title}</h1><p style="font-family:Georgia;color:#444">${x.words.intro}</p>
    ${sections(x).map(([t, r]) => `<h2 style="font-family:Georgia;border-bottom:1px solid #aaa">${t}</h2>${r.map((f) => `<div style="display:flex;align-items:flex-end;margin:9px 0"><span style="font-family:Georgia;font-size:13px;flex:none;padding-right:8px">${f.label}</span><span style="flex:1;border-bottom:1.5px dotted #888;${f.ticks ? 'border:0' : `font:${pen === "'Ink Free'" ? 20 : 16}px/1.15 ${pen};color:${ink};padding-left:${6 + (f.k.length * 7) % 20}px`}">${f.value || '&nbsp;'}</span></div>`).join('')}`).join('')}
    <div style="font-family:Georgia">${declared(x)}<p>${x.words.date} <span style="font:16px ${pen};color:${ink}">${x.form.date}</span></p>${ending(x)}</div>`)
  },

  dense: (x) => page(x, `<div style="display:flex;justify-content:space-between;border-bottom:2px solid #000"><h1 style="font-size:18px">${x.words.title}</h1><span>${buyer}</span></div><p style="font-size:10px">${x.words.intro}</p>
    <div style="display:grid;grid-template-columns:1.25fr 1fr;gap:4px 34px">${sections(x).map(([t, r], i) => `<div style="${i === 0 ? 'grid-row:1/3' : ''}"><h2 style="font-size:12px;background:#222;color:#fff;padding:2px 8px;margin:8px 0">${t}</h2>${r.map((f) => `<div style="display:grid;grid-template-columns:135px 1fr;border-bottom:1px solid #ccc;padding:5px 0"><span style="color:#555">${f.label}</span><b>${f.value || '&nbsp;'}</b></div>`).join('')}</div>`).join('')}</div>
    ${declared(x)}<div style="display:flex;gap:30px;align-items:flex-end"><p>${x.words.date}: ${x.form.date}</p><div style="flex:1">${ending(x)}</div></div>`, 'font-size:12px', 'wide'),

  official: (x) => {
    let no = 0
    return page(x, `<div style="display:flex;border:2px solid #333"><div style="padding:10px 14px;border-right:2px solid #333;font-weight:800;font-size:22px">F-${300 + x.n}</div><div style="flex:1;padding:8px 14px"><h1 style="font-size:21px;margin:0">${x.words.title}</h1><span style="font-size:11px">${x.words.intro}</span></div></div>
    ${sections(x).map(([t, r], i) => `<div style="background:#d9dee5;border:1px solid #333;padding:4px 10px;margin-top:12px;font-weight:700">${'ABC'[i]}. ${t}</div><div style="display:flex;flex-wrap:wrap;border-left:1px solid #333">${r.map((f) => `<div style="flex:${f.ticks || ['legalName', 'address', 'accountNumber'].includes(f.k) ? '1 0 100%' : '1 0 50%'};border:1px solid #333;border-width:0 1px 1px 0;padding:3px 8px 6px"><div style="font-size:10px;color:#444"><b>${++no}</b>&nbsp; ${f.label}</div><div style="min-height:20px;font-size:14px">${f.value}</div></div>`).join('')}</div>`).join('')}
    <div style="background:#d9dee5;border:1px solid #333;padding:4px 10px;margin-top:12px;font-weight:700">D. ${x.words.sections[3]}</div><div style="border:1px solid #333;border-top:0;padding:2px 12px 8px">${declared(x)}<p>${x.words.date}: ${x.form.date}</p>${ending(x)}</div>`)
  },

  sidebar: (x) => {
    const [a, b, c] = sections(x), item = (f) => `<div style="margin-bottom:13px"><div style="font-size:10.5px;letter-spacing:.04em;opacity:.75">${f.label}</div><div style="font-size:14.5px">${f.value}</div></div>`
    return page(x, `<div style="position:absolute;inset:0 auto 0 0;width:272px;background:${color(x)};color:#fff;padding:52px 26px"><h1 style="font-size:22px">${x.words.title}</h1><hr style="border:0;border-top:1px solid #fff8;margin:18px 0"><h2>${b[0]}</h2>${b[1].map(item).join('')}<h2 style="margin-top:34px">${c[0]}</h2>${c[1].map(item).join('')}</div>
    <div style="margin-left:248px"><h2 style="margin-top:4px;font-size:19px;color:${color(x)}">${a[0]}</h2>${a[1].map((f) => item(f).replace('14.5px', '16.5px').replace('opacity:.75', 'color:#666')).join('')}<p style="margin-top:22px;color:#555">${x.words.intro}</p>${declared(x)}<p>${x.words.date}: ${x.form.date}</p>${ending(x)}</div>`)
  },

  bilingual: (x) => page(x, `<div style="text-align:center;border:3px double ${color(x)};padding:${x.india ? 6 : 12}px;color:${color(x)}"><h1>${x.words.title}</h1><div style="font-size:16px">${WORDS.en.title}</div></div>
    <table style="margin-top:${x.india ? 8 : 18}px;line-height:1.25">${rows(x).map((r) => `<tr><td class="k" style="border-bottom:1px solid #ccc;padding:${x.india ? 5 : 9}px 8px;width:235px;font-weight:600">${r.label}<small>${r.english}</small></td><td style="border-bottom:1px solid #ccc;padding:${x.india ? 5 : 9}px 8px">${r.value.includes(' / ') && !r.ticks ? r.value.replace(' / ', '<br>') : r.value || '&nbsp;'}</td></tr>`).join('')}</table>
    ${declared(x)}<p style="font-size:12px;color:#666">${WORDS.en.declaration}</p><p>${x.words.date} (Date): ${x.form.date}</p>${ending(x)}`),

  typewriter: (x) => page(x, `<div style="white-space:pre-wrap">${x.words.title.toUpperCase()}\n${'='.repeat(x.words.title.length)}\n\n${x.words.intro}\n\n</div>
    ${sections(x).map(([t, r]) => `<div style="margin-bottom:14px">-- ${t.toUpperCase()} --${r.map((f) => `<div style="display:flex;margin-top:7px"><span style="flex:none;width:262px;overflow:hidden;white-space:nowrap">${f.label} ${'.'.repeat(40)}</span><span>&nbsp;${f.value}</span></div>`).join('')}</div>`).join('')}${declared(x)}<p>${x.words.date}: ${x.form.date}</p>${ending(x)}`, `font:14.5px/1.4 'Courier New',monospace;background:#fbf8ee`),

  portal: (x) => page(x, `<div style="font-size:10px;color:#777;display:flex;justify-content:space-between"><span>${x.form.date}</span><span>https://suppliers.sample-buyer.example/registration/${1000 + x.n}</span></div>
    <h1 style="font-weight:400;margin-top:14px">${x.words.title} <span style="color:#999">#${1000 + x.n}</span></h1>
    ${sections(x).map(([t, r]) => `<h2 style="color:#0b6bcb;font-weight:600;margin-top:22px">▾ ${t}</h2>${r.map((f, i) => `<div style="display:flex;padding:6px 10px;background:${i % 2 ? '#fff' : '#f3f6fa'}"><span style="width:240px;text-align:right;padding-right:18px;color:#555">${f.label}</span><span style="flex:1">${f.value || '<span style="color:#aaa">—</span>'}</span></div>`).join('')}`).join('')}
    ${declared(x)}<p>${x.words.date}: ${x.form.date}</p>${ending(x)}`),
}
FORMS.word = null // written by Word itself, see make.mjs

/** Business letters. The details are inside the sentences. */
const LETTERS = {
  DE: (x, f) => `<p style="text-align:right">${f.legalName}<br>${f.address}<br>${f.country}</p><p>${buyer}<br>Einkauf</p><p style="text-align:right">${x.form.date}</p><p><b>${x.words.title}: Anmeldung als ${x.words.kinds[x.kind].toLowerCase().replace('lieferant', 'Lieferant')}</b></p><p>Sehr geehrte Damen und Herren,</p>
    <p>hiermit melden wir uns als neuer Lieferant an. Unser Unternehmen heißt <b>${f.legalName}</b> (Rechtsform ${f.entityType}) und hat seinen Sitz in ${f.address}. Unsere Umsatzsteuer-Identifikationsnummer lautet ${f.taxNumber}.</p>
    <p>Ihre Ansprechperson bei uns ist ${f.contactName}. Sie erreichen uns unter ${f.phone} oder per E-Mail an ${f.email}.</p>
    <p>Bitte überweisen Sie Rechnungsbeträge auf unser Konto bei der ${f.bankName}, IBAN ${f.accountNumber}, BIC ${f.bankCode}. Kontoinhaber ist ${f.accountHolder}.</p>${declared(x)}<p>Mit freundlichen Grüßen</p>${ending(x)}`,
  ES: (x, f) => `<p>${f.legalName}<br>${f.address}<br>${f.country}</p><p style="text-align:right">${x.form.date}</p><p><b>Asunto: ${x.words.title} (proveedor nuevo)</b></p><p>Estimados señores de ${buyer}:</p>
    <p>Por la presente solicitamos el alta como proveedor nuevo. Nuestra razón social es <b>${f.legalName}</b>, con forma jurídica ${f.entityType}, NIF ${f.taxNumber} y domicilio social en ${f.address}.</p>
    <p>La persona de contacto es ${f.contactName}, teléfono ${f.phone}, correo electrónico ${f.email}.</p>
    <p>Los pagos deben hacerse a la cuenta de ${f.bankName} con IBAN ${f.accountNumber} y BIC ${f.bankCode}, cuyo titular es ${f.accountHolder.replace(/\.$/, '')}.</p>${declared(x)}<p>Atentamente,</p>${ending(x)}`,
  UK: (x, f) => `<p style="text-align:right"><b>${f.legalName}</b><br>${f.address}</p><p>${x.form.date}</p><p>To: ${buyer}, Purchasing</p><p><b>${x.words.title}: new supplier</b></p><p>Dear Sir or Madam,</p>
    <p>Please register us as a new supplier. We trade as a ${f.entityType.toLowerCase()} under the registered name <b>${f.legalName}</b>. Our registered office is ${f.address}, ${f.country}, and our VAT number is ${f.taxNumber}.</p>
    <p>Your contact here is ${f.contactName}, who can be reached on ${f.phone} or at ${f.email}.</p>
    <p>Payments should go to our account at ${f.bankName}: account name ${f.accountHolder}, account number ${f.accountNumber}, sort code ${f.bankCode}.</p>${declared(x)}<p>Yours faithfully,</p>${ending(x)}`,
  IN: (x, f) => `<p><b>${f.legalName}</b><br>${f.address}, ${f.state}</p><p style="text-align:right">${x.form.date}</p><p>The Purchase Manager<br>${buyer}</p><p><b>Subject: supplier registration, new supplier</b></p><p>Respected Sir / Madam,</p>
    <p>We request you to register us as a new supplier. Our firm, <b>${f.legalName}</b>, is a limited liability partnership (LLP / Partnership) at ${f.address}, ${f.state}. Our PAN is ${f.pan} and our GSTIN is ${f.gstin}. We are ${x.form.msme === 'Yes' ? '' : 'not '}registered as an MSME.</p>
    <p>Our contact person is ${f.contactName}, phone ${f.phone}, e-mail ${f.email}.</p>
    <p>Kindly make all payments to ${f.accountHolder}, account number ${f.accountNumber} with ${f.bankName}, IFSC ${f.ifsc}.</p>${declared(x)}<p>Thanking you,</p>${ending(x)}`,
}

export const form = (x) => FORMS[x.look[0]](x)

// -------------------------------------------------------------- other papers

const since = (x) => ({ DE: '03.02.2019', US: '02/03/2019', CN: '2019年2月3日' }[x.c] ?? '03/02/2019')

export function taxPaper(x) {
  const w = x.words, t = x.tax, c = x.country, number = pretty(x, 'taxNumber', t.taxNumber), tag = t.taxLabel ?? c.tax
  const facts = [[w.taxName, t.legalName], [tag, number], [w.taxForm, t.entityType], [w.taxAddress, t.address], [w.taxSince, since(x)], [w.taxStatus, w.active]]
  if (x.look[1] === 'card') return page(x, `<p style="color:#666">${c.office}</p><div style="border:1.5px solid ${color(x)};border-radius:16px;width:560px;margin:60px auto;padding:26px 30px;background:linear-gradient(135deg,#f6f9ff,#e7eefb)"><div style="display:flex;justify-content:space-between;align-items:baseline;gap:20px"><b style="color:${color(x)};font-size:16px">${c.paper}</b><span style="font:700 25px Consolas">${esc(number)}</span></div>
    <div style="margin-top:22px;font-size:11px;color:#666">${w.taxName}</div><div style="font-size:18px;font-weight:600">${esc(t.legalName)}</div><div style="margin-top:12px;font-size:11px;color:#666">${w.taxAddress}</div><div>${esc(t.address)}</div><div style="margin-top:12px;font-size:11px;color:#666">${w.taxSince}</div><div>${since(x)}</div></div>`)
  if (x.look[1] === 'extract') return page(x, `<div style="border-left:6px solid ${color(x)};padding-left:16px"><div style="color:#555">${c.office}</div><h1>${c.paper}</h1></div><table style="margin-top:30px">${facts.map(([k, v], i) => `<tr style="background:${i % 2 ? '#fff' : '#f2f2ee'}"><td style="padding:11px 12px;width:260px;color:#555">${k}</td><td style="padding:11px 12px;font-weight:600">${esc(v)}</td></tr>`).join('')}</table><p style="margin-top:26px;color:#777;font-size:12px">${since(x)} · N° ${7000 + x.n}</p>`, `font-family:Candara,'Segoe UI',sans-serif`)
  if (x.look[1] === 'letter') {
    const text = c.lang === 'de' ? `Ihrem Unternehmen wurde die folgende Umsatzsteuer-Identifikationsnummer erteilt. Bitte geben Sie sie auf allen Rechnungen an.` : 'The number below has been assigned to your business. Please keep this notice with your permanent records.'
    return page(x, `<div style="display:flex;justify-content:space-between"><b>${c.office}</b><span>${since(x)}</span></div><p style="margin:56px 0 40px">${esc(t.legalName)}<br>${esc(t.address)}</p><h1 style="font-size:19px">${c.paper}</h1><p>${text}</p><p style="font:700 23px Consolas;margin:28px 0;text-align:center">${tag}: ${esc(number)}</p><p>${w.taxName}: ${esc(t.legalName)}<br>${w.taxForm}: ${esc(t.entityType)}<br>${w.taxStatus}: ${w.active}</p><p style="margin-top:50px">${c.office}</p>`, `font:15px/1.6 'Times New Roman',serif;padding:64px 80px`)
  }
  return page(x, `<div style="border:2px solid ${color(x)};outline:1px solid ${color(x)};outline-offset:5px;height:${x.c === 'CN' ? 620 : 800}px;padding:44px 48px;text-align:center"><div>${c.office}</div><h1 style="margin:18px 0 30px;font-size:${x.c === 'CN' ? 44 : 27}px;letter-spacing:${x.c === 'CN' ? 14 : 0}px;color:${color(x)}">${c.paper}</h1>
    <div style="text-align:left;font-size:16px">${facts.map(([k, v]) => `<div style="display:flex;padding:10px 0;border-bottom:1px solid #ddd"><span style="width:220px;flex:none;color:#666">${k}</span><b>${esc(v)}</b></div>`).join('')}</div></div>`)
}

const indianAddress = (x) => x.gst.english ? `${x.v.address.match(/^\d+/)[0]}, Sample Industrial Estate, ${x.v.state}` : x.v.address
export const gstShown = (x) => ({ address: indianAddress(x), state: x.gst.english ? x.v.state : x.v.ownState })

export function gstPaper(x) {
  const w = x.gst.english ? WORDS.en : x.words, [title, number, name, place, state, date] = w.gst, s = gstShown(x)
  const facts = [[number, x.gst.gstin], [name, x.gst.legalName], [place, s.address], [state, s.state], [date, '03/02/2019']]
  return page(x, x.look[1] === 'table' ? `<h1 style="border-bottom:4px solid ${color(x)};padding-bottom:10px">${title}</h1><table style="margin-top:26px">${facts.map(([k, v]) => `<tr><td style="border:1px solid #999;padding:12px;width:260px;background:#f4f4f4">${k}</td><td style="border:1px solid #999;padding:12px"><b>${esc(v)}</b></td></tr>`).join('')}</table>`
    : `<div style="border:6px double ${color(x)};padding:40px 44px;height:700px"><h1 style="text-align:center;color:${color(x)}">${title}</h1><div style="margin-top:36px;font-size:16px">${facts.map(([k, v]) => `<div style="margin:18px 0"><div style="font-size:12px;color:#666">${k}</div><b>${esc(v)}</b></div>`).join('')}</div></div>`)
}

export function panPaper(x) {
  const [title, name, number, date] = (x.pan.english ? WORDS.en : x.words).panCard
  return page(x, `<div style="width:520px;margin:70px auto;border:1px solid #6d86a8;border-radius:14px;padding:24px 28px;background:linear-gradient(120deg,#eaf3fb,#fdf6e8)"><b style="font-size:16px">${title}</b><div style="margin-top:20px;font-size:11px;color:#555">${name}</div><div style="font-size:17px">${esc(x.pan.legalName)}</div><div style="margin-top:14px;font-size:11px;color:#555">${number}</div><div style="font:700 25px Consolas">${x.pan.pan}</div><div style="margin-top:14px;font-size:11px;color:#555">${date}</div><div>03/02/2019</div></div>`)
}

/** The visible number is a picture, and the text behind it still says what was there before. */
const changed = (shown, before) => `<span style="position:relative;display:inline-block"><span style="position:absolute;left:0;top:4px;font-size:9px;color:#fff">${before}</span><canvas class="shown" data-text="${shown}" width="760" height="52" style="position:relative;width:380px;height:26px"></canvas></span>`

export function bankPaper(x) {
  const w = x.words, b = x.bank, name = x.country.bank, code = x.india ? b.ifsc : pretty(x, 'bankCode', b.bankCode), codeTag = x.india ? w.ifsc : x.country.code
  const account = b.hidden ? changed(pretty(x, 'accountNumber', b.accountNumber), pretty(x, 'accountNumber', b.hidden)) : esc(pretty(x, 'accountNumber', b.accountNumber))
  const facts = [[w.holder, esc(b.accountHolder)], [label(x, 'accountNumber'), account], ...(code ? [[codeTag, esc(code)]] : []), [w.bankName, esc(name)]]
  const accent = COLORS[(x.n + 3) % COLORS.length]
  if (x.look[2] === 'slip') return page(x, `<div style="border:1.5px dashed #666;padding:22px 26px;margin-top:40px"><div style="display:flex;justify-content:space-between"><b style="font-size:19px;color:${accent}">${esc(name)}</b><b>${w.slip}</b></div><div style="display:grid;grid-template-columns:1fr 1fr;gap:16px 24px;margin-top:22px">${facts.slice(0, -1).map(([k, v], i) => `<div style="border:1px solid #bbb;padding:7px 12px;${i < 2 ? 'grid-column:1/-1' : ''}"><div style="font-size:11px;color:#666">${k}</div><div style="font-size:17px;font-family:${i ? 'Consolas' : 'inherit'}">${v}</div></div>`).join('')}</div></div>`)
  if (x.look[2] === 'statement') return page(x, `<div style="background:${accent};color:#fff;margin:-48px -54px 26px;padding:26px 54px;display:flex;justify-content:space-between"><b style="font-size:21px">${esc(name)}</b><span>${w.statement}</span></div><table style="width:78%">${facts.slice(0, -1).map(([k, v]) => `<tr><td style="padding:5px 0;color:#666;width:210px">${k}</td><td><b>${v}</b></td></tr>`).join('')}</table>
    <table style="margin-top:34px">${[[w.opening, '1.250,00'], [w.movement, '480,00'], [w.closing, '1.730,00']].map(([k, v]) => [k, ['en', 'zh', 'hi'].includes(x.country.lang) ? v.replace(/[.,]/g, (c) => (c === '.' ? ',' : '.')) : v]).map(([k, v], i) => `<tr style="${i === 2 ? 'font-weight:700' : ''}"><td style="border-bottom:1px solid #ccc;padding:9px 4px">${k}</td><td style="border-bottom:1px solid #ccc;text-align:right">${v}</td></tr>`).join('')}</table>`)
  return page(x, `<b style="font-size:21px;color:${accent}">${esc(name)}</b><p style="text-align:right">${x.v.date}</p><h1 style="font-size:20px;margin-top:40px">${w.bankTitle}</h1><p>${w.bankText}</p><div style="margin:26px 0">${facts.map(([k, v]) => `<p>${k}: <b>${v}</b></p>`).join('')}</div><p style="margin-top:44px">${esc(name)}<br>${w.bankSign}</p>`, 'font-size:15.5px;padding:64px 76px')
}

export function billPaper(x) {
  const [title, customer, amount, place] = x.words.bill
  return page(x, `<div style="border-top:10px solid #e8a200;padding-top:16px"><h1>${title}</h1><p>Energía Muestra Clara</p></div><table style="margin-top:30px">${[[customer, x.v.legalName], [place, x.v.address], ['kWh', '412'], [amount, '96,40 €']].map(([k, v]) => `<tr><td style="padding:12px 4px;border-bottom:1px solid #ddd;color:#666;width:240px">${k}</td><td style="border-bottom:1px solid #ddd"><b>${esc(v)}</b></td></tr>`).join('')}</table>`)
}

/** A simple page that Word turns into a real .docx file. */
export function wordForm(x, picture) {
  const tick = (on) => (on ? '☒' : '☐'), w = x.words, mark = (options, i) => options.map((o, n) => `${tick(n === i)} ${o}`).join('&nbsp;&nbsp; ')
  const font = x.country.lang === 'hi' ? 'Nirmala UI' : ['Calibri', 'Georgia', 'Verdana'][x.n % 3]
  const value = (r) => r.k === 'requestType' ? mark(w.kinds, x.kind) : r.k === 'msme' ? mark([w.yes, w.no], x.form.msme === 'Yes' ? 0 : 1) : r.k === 'entityType' && x.india ? mark(w.entities, ENTITY[x.form.entityType]) : r.value || '&nbsp;'
  return `<html><head><meta charset="utf-8"><style>@page{size:A4;margin:1.8cm}body{font-family:'${font}';font-size:10.5pt}td{padding:4pt 6pt;vertical-align:top}</style></head><body><h2 style="font-family:'${font}';color:${color(x)}">${w.title}</h2><p>${w.intro}</p>
    ${sections(x).map(([t, r]) => `<p><b>${t}</b></p><table border="1" cellspacing="0" style="border-collapse:collapse;width:100%">${r.map((f) => `<tr><td width="34%" style="background:#eef1f5">${f.label}</td><td>${value(f)}</td></tr>`).join('')}</table>`).join('')}
    <p>${tick(x.declared)} ${w.declaration}</p><p>${w.date}: ${x.form.date}</p><table width="100%"><tr><td width="50%">${x.signed ? `<img src="${picture('sign')}" width="215" height="78">` : ''}</td><td>${x.stamped ? `<img src="${picture('stamp')}" width="215" height="92">` : ''}</td></tr><tr><td>${w.signature}</td><td>${w.stamp}</td></tr></table><p style="font-size:8pt;color:#888">${w.sample} ${x.country.lang === 'en' ? '' : WORDS.en.sample}</p></body></html>`
}
export const pictures = (x) => ({ sign: signature(x), stamp: `<div style="position:relative;width:215px;height:92px">${stamp(x)}</div>` })
