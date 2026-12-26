// Made-up tax and bank numbers. The check digits are right, but every number is from a range that is not given out:
// a German number starting with 0, a French one with 000, a Chinese one for region 000000, an American one with 00.

/** Always the same digits for the same seed, so the files and the database agree. */
export function digits(seed, n) {
  let x = 2166136261, out = ''
  for (const c of String(seed)) x = Math.imul(x ^ c.charCodeAt(0), 16777619) >>> 0
  while (out.length < n) {
    x = (Math.imul(x, 1103515245) + 12345) >>> 0
    out += (x >>> 16) % 10
  }
  return out
}

const mod97 = (s) => [...s].reduce((r, c) => (r * 10 + +c) % 97, 0)
const letters = (s) => [...s].map((c) => parseInt(c, 36)).join('')
export const iban = (country, rest) => country + String(98 - mod97(letters(rest + country + '00'))).padStart(2, '0') + rest

const luhn = (s) => [...s].reverse().reduce((t, c, i) => t + (i % 2 ? (+c * 2 > 9 ? +c * 2 - 9 : +c * 2) : +c), 0) % 10 === 0
const withLuhn = (s) => s + [...'0123456789'].find((d) => luhn(s + d))

function german(seed) {
  const d = '0' + digits(seed, 7)
  let check = 5
  for (const c of d) check = (((check || 10) * 2) % 11 + +c) % 10
  return 'DE' + d + [...'0123456789'].find((n) => (((check || 10) * 2) % 11 + +n) % 10 === 1)
}

function french(seed) {
  const siren = withLuhn('000' + digits(seed, 5))
  return 'FR' + String(mod97(siren + '12')).padStart(2, '0') + siren
}

function british(seed) {
  const d = '0' + digits(seed, 6)
  const sum = [...d].reduce((t, c, i) => t + +c * (8 - i), 0)
  return 'GB' + d + String((97 - (sum % 97)) % 97).padStart(2, '0')
}

function chinese(seed) {
  const abc = '0123456789ABCDEFGHJKLMNPQRTUWXY', head = '91000000MA' + digits(seed, 7)
  let sum = 0, weight = 1
  for (const c of head) {
    sum += abc.indexOf(c) * weight
    weight = (weight * 3) % 31
  }
  return head + abc[(31 - (sum % 31)) % 31]
}

export const tax = {
  DE: german, FR: french, UK: british, CN: chinese,
  ES: (seed) => 'B' + withLuhn('00' + digits(seed, 5)),
  MX: (seed, name) => name.normalize('NFD').replace(/[^A-Za-z]/g, '').slice(0, 1).toUpperCase() + 'ZZ' + '300230' + 'T' + digits(seed, 2), // 30 February
  US: (seed) => '00' + digits(seed, 7),
  IT: (seed) => 'IT' + withLuhn('0000' + digits(seed, 6)),
  AE: (seed) => '000' + digits(seed, 12),
}

const routing = (d) => d + String((10 - ([...d].reduce((t, c, i) => t + +c * [3, 7, 1][i % 3], 0) % 10)) % 10)
const clabe = (d) => d + String((10 - ([...d].reduce((t, c, i) => t + ((+c * [3, 7, 1][i % 3]) % 10), 0) % 10)) % 10)

/** account and bank code */
export const bank = {
  DE: (s) => [iban('DE', '0' + digits('b' + s, 17)), 'ZZMBDEFF'],
  FR: (s) => [iban('FR', '00' + digits('b' + s, 21)), 'ZZEXFRPP'],
  ES: (s) => [iban('ES', '00' + digits('b' + s, 18)), 'ZZEJESMM'],
  IT: (s) => [iban('IT', 'X00' + digits('b' + s, 20)), 'ZZBEITMM'],
  AE: (s) => [iban('AE', '00' + digits('b' + s, 17)), 'ZZSGAEAD'],
  MX: (s) => [clabe('000' + digits('b' + s, 14)), 'ZZMCMXMM'],
  CN: (s) => ['99' + digits('b' + s, 17), '999' + digits('c' + s, 9)],
  US: (s) => ['99' + digits('b' + s, 8), routing('99' + digits('c' + s, 6))],
  UK: (s) => ['9' + digits('b' + s, 7), '00' + digits('c' + s, 4)],
  IN: (s) => ['9977' + digits('b' + s, 8), 'ZNDB0000' + (200 + +digits('c' + s, 2))],
}

/** Same system as the app's own made-up Indian businesses, but 2000 and up, so none is used twice. */
export function indian(n, letter, initial, state) {
  const abc = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ', pan = 'ZZ' + String.fromCharCode(65 + (n % 26)) + letter + initial + (2000 + n) + String.fromCharCode(65 + ((n * 7) % 26))
  const head = state + pan + '1Z'
  const sum = [...head].reduce((t, c, i) => {
    const p = abc.indexOf(c) * (i % 2 ? 2 : 1)
    return t + Math.floor(p / 36) + (p % 36)
  }, 0)
  return [pan, head + abc[(36 - (sum % 36)) % 36]]
}

/** One digit changed, so the check digit no longer fits. */
export function typo(s, at) {
  return s.slice(0, at) + ((+s[at] + 1) % 10) + s.slice(at + 1)
}
