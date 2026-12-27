// Convertit une police WOFF2 en TTF (Android ne lit pas le WOFF2). Usage : node woff2ttf.js entree.woff2 sortie.ttf
const fs = require('fs'), zlib = require('zlib')
const src = fs.readFileSync(process.argv[2])
const TAGS = 'cmap head hhea hmtx maxp name OS/2 post cvt  fpgm glyf loca prep CFF  VORG EBDT EBLC gasp hdmx kern LTSH PCLT VDMX vhea vmtx BASE GDEF GPOS GSUB EBSC JSTF MATH CBDT CBLC COLR CPAL SVG  sbix acnt avar bdat bloc bsln cvar fdsc feat fmtx fvar gvar hsty just lcar mort morx opbd prop trak Zapf Silf Glat Gloc Feat Sill'
const tagAt = i => TAGS.substr(i * 5, 4)
let p = 48
const base128 = () => { let v = 0; for (;;) { const b = src[p++]; v = v * 128 + (b & 127); if (!(b & 128)) return v } }
const flavor = src.readUInt32BE(4), n = src.readUInt16BE(12), size = src.readUInt32BE(20)
const tables = []
for (let i = 0; i < n; i++) {
  const f = src[p++]; let tag
  if ((f & 63) === 63) { tag = src.toString('latin1', p, p + 4); p += 4 } else tag = tagAt(f & 63)
  const version = f >> 6, orig = base128(), special = tag === 'glyf' || tag === 'loca'
  const transformed = special ? version === 0 : version !== 0
  tables.push({ tag, transformed, orig, len: transformed ? base128() : orig })
}
const data = zlib.brotliDecompressSync(src.subarray(p, p + size))
let at = 0
for (const t of tables) { t.data = data.subarray(at, at + t.len); at += t.len }
if (at !== data.length) throw Error('longueurs incoherentes')
const get = tag => tables.find(t => t.tag === tag)
class R { constructor(b) { this.b = b; this.p = 0 }
  u8() { return this.b[this.p++] } u16() { this.p += 2; return this.b.readUInt16BE(this.p - 2) } i16() { this.p += 2; return this.b.readInt16BE(this.p - 2) }
  short() { const c = this.u8(); return c === 253 ? this.u16() : c === 255 ? this.u8() + 253 : c === 254 ? this.u8() + 506 : c }
  take(k) { this.p += k; return this.b.subarray(this.p - k, this.p) } }
const xMins = []
const glyf = get('glyf')
if (glyf && glyf.transformed) {
  const b = glyf.data, option = b.readUInt16BE(2), count = b.readUInt16BE(4), format = b.readUInt16BE(6)
  let q = 36
  const S = [0, 1, 2, 3, 4, 5, 6].map(i => { const l = b.readUInt32BE(8 + i * 4); q += l; return b.subarray(q - l, q) })
  const [nc, np, fl, gl, co, bb, ins] = S.map(s => new R(s))
  const overlap = option & 1 ? b.subarray(q) : null
  const bitmap = bb.take(((count + 31) >> 5) << 2)
  const out = [], loca = [0]; let total = 0
  const sign = (f, v) => f & 1 ? v : -v
  for (let g = 0; g < count; g++) {
    const c = nc.i16(), explicit = bitmap[g >> 3] & (128 >> (g & 7))
    let parts = []; let xMin = 0
    if (c === 0) { if (explicit) throw Error('cadre sur glyphe vide') }
    else if (c === -1) {
      const start = co.p; let flags, instr = false
      do { flags = co.u16(); co.u16(); co.p += flags & 1 ? 4 : 2; co.p += flags & 8 ? 2 : flags & 64 ? 4 : flags & 128 ? 8 : 0; if (flags & 256) instr = true } while (flags & 32)
      const box = bb.take(8); xMin = box.readInt16BE(0)
      parts = [Buffer.from([255, 255]), box, co.b.subarray(start, co.p)]
      if (instr) { const l = gl.short(), h = Buffer.alloc(2); h.writeUInt16BE(l); parts.push(h, ins.take(l)) }
    } else {
      const ends = []; let pts = 0
      for (let i = 0; i < c; i++) { pts += np.short(); ends.push(pts - 1) }
      let x = 0, y = 0, box = [32767, 32767, -32768, -32768]
      const F = [], X = [], Y = []
      for (let i = 0; i < pts; i++) {
        const raw = fl.u8(), f = raw & 127; let dx, dy
        if (f < 10) { dx = 0; dy = sign(f, ((f & 14) << 7) + gl.u8()) }
        else if (f < 20) { dx = sign(f, (((f - 10) & 14) << 7) + gl.u8()); dy = 0 }
        else if (f < 84) { const a = f - 20, d = gl.u8(); dx = sign(f, 1 + (a & 48) + (d >> 4)); dy = sign(f >> 1, 1 + ((a & 12) << 2) + (d & 15)) }
        else if (f < 120) { const a = f - 84; dx = sign(f, 1 + (Math.floor(a / 12) << 8) + gl.u8()); dy = sign(f >> 1, 1 + (((a % 12) >> 2) << 8) + gl.u8()) }
        else if (f < 124) { const a = gl.u8(), d = gl.u8(), e = gl.u8(); dx = sign(f, (a << 4) + (d >> 4)); dy = sign(f >> 1, ((d & 15) << 8) + e) }
        else { dx = sign(f, gl.u16()); dy = sign(f >> 1, gl.u16()) }
        x += dx; y += dy
        box = [Math.min(box[0], x), Math.min(box[1], y), Math.max(box[2], x), Math.max(box[3], y)]
        let flag = raw >> 7 ? 0 : 1
        const enc = (d, list, s, same) => { if (d === 0) flag |= same; else if (Math.abs(d) < 256) { flag |= s | (d > 0 ? same : 0); list.push(Math.abs(d)) } else list.push((d >> 8) & 255, d & 255) }
        enc(dx, X, 2, 16); enc(dy, Y, 4, 32)
        if (i === 0 && overlap && overlap[g >> 3] & (128 >> (g & 7))) flag |= 64
        F.push(flag)
      }
      const l = gl.short(), head = Buffer.alloc(10 + 2 * c + 2)
      head.writeInt16BE(c)
      if (explicit) bb.take(8).copy(head, 2); else box.forEach((v, i) => head.writeInt16BE(v, 2 + 2 * i))
      ends.forEach((e, i) => head.writeUInt16BE(e, 10 + 2 * i)); head.writeUInt16BE(l, 10 + 2 * c)
      xMin = head.readInt16BE(2)
      parts = [head, ins.take(l), Buffer.from(F), Buffer.from(X), Buffer.from(Y)]
    }
    xMins.push(xMin)
    let glyph = Buffer.concat(parts); glyph = Buffer.concat([glyph, Buffer.alloc(-glyph.length & 3)])
    out.push(glyph); total += glyph.length; loca.push(total)
  }
  for (const s of [nc, np, fl, gl, co, bb, ins]) if (s.p !== s.b.length) throw Error('flux non consomme')
  glyf.data = Buffer.concat(out)
  const L = Buffer.alloc(loca.length * 4); loca.forEach((v, i) => L.writeUInt32BE(v, i * 4)); get('loca').data = L
  get('head').data = Buffer.from(get('head').data); get('head').data.writeInt16BE(1, 50)
}
const hmtx = get('hmtx')
if (hmtx.transformed) {
  const r = new R(hmtx.data), f = r.u8(), m = get('hhea').data.readUInt16BE(34), k = get('maxp').data.readUInt16BE(4), o = Buffer.alloc(m * 4 + (k - m) * 2)
  for (let i = 0; i < m; i++) o.writeUInt16BE(r.u16(), i * 4)
  for (let i = 0; i < m; i++) o.writeInt16BE(f & 1 ? xMins[i] : r.i16(), i * 4 + 2)
  for (let i = m; i < k; i++) o.writeInt16BE(f & 2 ? xMins[i] : r.i16(), m * 4 + (i - m) * 2)
  hmtx.data = o
}
const sum = b => { let s = 0; const c = Buffer.concat([b, Buffer.alloc(-b.length & 3)]); for (let i = 0; i < c.length; i += 4) s = (s + c.readUInt32BE(i)) >>> 0; return s }
const head = get('head'); head.data = Buffer.from(head.data); head.data.writeUInt32BE(0, 8)
tables.sort((a, b) => a.tag < b.tag ? -1 : 1)
const dir = Buffer.alloc(12 + 16 * n), pow = Math.floor(Math.log2(n))
dir.writeUInt32BE(flavor); dir.writeUInt16BE(n, 4); dir.writeUInt16BE(16 << pow, 6); dir.writeUInt16BE(pow, 8); dir.writeUInt16BE(n * 16 - (16 << pow), 10)
let off = dir.length; const body = []
tables.forEach((t, i) => { const d = 12 + i * 16; dir.write(t.tag, d, 'latin1'); dir.writeUInt32BE(sum(t.data), d + 4); dir.writeUInt32BE(off, d + 8); dir.writeUInt32BE(t.data.length, d + 12)
  const pad = Buffer.concat([t.data, Buffer.alloc(-t.data.length & 3)]); t.off = off; body.push(pad); off += pad.length })
const font = Buffer.concat([dir, ...body]); font.writeUInt32BE((0xB1B0AFBA - sum(font)) >>> 0, head.off + 8)
fs.writeFileSync(process.argv[3], font)
console.log(font.length, tables.map(t => t.tag).join(' '))
