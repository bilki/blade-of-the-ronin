#!/usr/bin/env node
// Compares the sound effects in assets/audio with those of a git ref (default origin/main): duration, peak, RMS and
// bytes raw and gzip. It checks the files are alike in level and length; it is not a listening test.
//
//   node scripts/compare-audio.mjs [ref] [dir]
import { execFileSync } from 'node:child_process';
import { readdirSync, readFileSync } from 'node:fs';
import { gzipSync } from 'node:zlib';

const ref = process.argv[2] ?? 'origin/main';
const dir = process.argv[3] ?? 'assets/audio';

function parse(buf) {
  let pos = 12, rate = 0;
  while (pos + 8 <= buf.length) {
    const id = buf.toString('ascii', pos, pos + 4), size = buf.readUInt32LE(pos + 4);
    if (id === 'fmt ') rate = buf.readUInt32LE(pos + 12);
    if (id === 'data') {
      const n = size / 2, x = new Float64Array(n);
      for (let i = 0; i < n; i++) x[i] = buf.readInt16LE(pos + 8 + 2 * i) / 32768;
      return { rate, x };
    }
    pos += 8 + size + (size & 1);
  }
  throw new Error('no data chunk');
}

const db = v => 20 * Math.log10(Math.max(v, 1e-9));
function stats({ rate, x }) {
  let peak = 0, sq = 0;
  for (const v of x) { peak = Math.max(peak, Math.abs(v)); sq += v * v; }
  return { rate, ms: (x.length * 1000) / rate, peak: db(peak), rms: db(Math.sqrt(sq / x.length)) };
}

const names = readdirSync(dir).filter(f => f.endsWith('.wav')).sort();
const row = (...c) => console.log(c.map((v, i) => String(v).padStart(i ? 9 : 16)).join(' '));
row('file', 'old ms', 'new ms', 'old peak', 'new peak', 'old rms', 'new rms', 'old B', 'new B', 'old gz', 'new gz');
const total = { ob: 0, nb: 0, og: 0, ng: 0 };
for (const name of names) {
  let oldBuf;
  try { oldBuf = execFileSync('git', ['show', `${ref}:${dir}/${name}`], { maxBuffer: 1 << 26 }); } catch { continue; }
  const newBuf = readFileSync(`${dir}/${name}`);
  const o = stats(parse(oldBuf)), n = stats(parse(newBuf));
  const og = gzipSync(oldBuf, { level: 9 }).length, ng = gzipSync(newBuf, { level: 9 }).length;
  total.ob += oldBuf.length; total.nb += newBuf.length; total.og += og; total.ng += ng;
  row(name.replace('.wav', ''), o.ms.toFixed(2), n.ms.toFixed(2), o.peak.toFixed(2), n.peak.toFixed(2), o.rms.toFixed(2), n.rms.toFixed(2),
    oldBuf.length, newBuf.length, og, ng);
}
console.log(`\ntotal raw ${total.ob} -> ${total.nb} bytes, gzip ${total.og} -> ${total.ng} bytes`);
