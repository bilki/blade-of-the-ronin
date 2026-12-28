#!/usr/bin/env node
/**
 * Compares PNG files in the working tree with the same files at a git ref, pixel by pixel, and prints each file's size
 * before and after (raw and gzip). Exits 1 if any pixel differs. No dependencies: it decodes PNGs itself.
 *
 *   node scripts/compare-pngs.mjs [ref] [directory]      defaults: origin/main assets/fighters
 *
 * Every pixel is compared as RGBA, including the colour of fully transparent pixels.
 */
import { execFileSync } from 'node:child_process';
import { readFileSync, readdirSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gzipSync, inflateSync } from 'node:zlib';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const ref = process.argv[2] ?? 'origin/main';
const dir = process.argv[3] ?? 'assets/fighters';

/** Decodes an 8-bit or lower, non-interlaced, grey/RGB/indexed/RGBA PNG into RGBA bytes. */
function decode(buf) {
  let pos = 8, header, palette = null, trns = null;
  const idat = [];
  while (pos < buf.length) {
    const len = buf.readUInt32BE(pos), kind = buf.toString('ascii', pos + 4, pos + 8), body = buf.subarray(pos + 8, pos + 8 + len);
    if (kind === 'IHDR') header = { w: body.readUInt32BE(0), h: body.readUInt32BE(4), depth: body[8], type: body[9], interlace: body[12] };
    else if (kind === 'PLTE') palette = body;
    else if (kind === 'tRNS') trns = body;
    else if (kind === 'IDAT') idat.push(body);
    pos += 12 + len;
  }
  const { w, h, depth, type } = header;
  if (header.interlace) throw new Error('interlaced PNG');
  const channels = { 0: 1, 2: 3, 3: 1, 4: 2, 6: 4 }[type];
  const bpp = Math.max(1, (channels * depth) >> 3), stride = (w * channels * depth + 7) >> 3;
  const data = inflateSync(Buffer.concat(idat));
  const rows = [];
  let prior = Buffer.alloc(stride);
  for (let y = 0; y < h; y++) {
    const kind = data[y * (stride + 1)], row = Buffer.from(data.subarray(y * (stride + 1) + 1, (y + 1) * (stride + 1)));
    for (let i = 0; i < stride; i++) {
      const a = i >= bpp ? row[i - bpp] : 0, b = prior[i], c = i >= bpp ? prior[i - bpp] : 0;
      let add = 0;
      if (kind === 1) add = a; else if (kind === 2) add = b; else if (kind === 3) add = (a + b) >> 1;
      else if (kind === 4) { const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c); add = pa <= pb && pa <= pc ? a : pb <= pc ? b : c; }
      row[i] = (row[i] + add) & 0xff;
    }
    rows.push(row); prior = row;
  }
  const rgba = Buffer.alloc(w * h * 4);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    const o = (y * w + x) * 4, row = rows[y];
    if (type === 6) { for (let k = 0; k < 4; k++) rgba[o + k] = row[x * 4 + k]; }
    else if (type === 2) { rgba[o] = row[x * 3]; rgba[o + 1] = row[x * 3 + 1]; rgba[o + 2] = row[x * 3 + 2]; rgba[o + 3] = 255; }
    else if (type === 3) {
      const i = depth === 8 ? row[x] : (row[(x * depth) >> 3] >> (8 - depth - ((x * depth) & 7))) & ((1 << depth) - 1);
      rgba[o] = palette[i * 3]; rgba[o + 1] = palette[i * 3 + 1]; rgba[o + 2] = palette[i * 3 + 2]; rgba[o + 3] = trns && i < trns.length ? trns[i] : 255;
    } else throw new Error(`colour type ${type} not supported`);
  }
  return { w, h, type, depth, rgba };
}

const names = readdirSync(join(root, dir)).filter(f => f.endsWith('.png')).sort();
const sum = { before: 0, after: 0, beforeGz: 0, afterGz: 0 };
let bad = 0;
console.log(`Comparing ${dir}/*.png in the working tree with ${ref}\n`);
console.log('| file | type | colours | before B | after B | before gzip B | after gzip B | differing pixels |');
console.log('|---|---|---:|---:|---:|---:|---:|---:|');
for (const f of names) {
  const before = execFileSync('git', ['show', `${ref}:${dir}/${f}`], { cwd: root, maxBuffer: 1 << 28 });
  const after = readFileSync(join(root, dir, f));
  const a = decode(before), b = decode(after);
  let diff = a.w === b.w && a.h === b.h ? 0 : a.w * a.h;
  if (!diff) for (let i = 0; i < a.rgba.length; i += 4) if (a.rgba.readUInt32BE(i) !== b.rgba.readUInt32BE(i)) diff++;
  const colours = new Set(); for (let i = 0; i < b.rgba.length; i += 4) colours.add(b.rgba.readUInt32BE(i));
  bad += diff;
  sum.before += before.length; sum.after += after.length; sum.beforeGz += gzipSync(before, { level: 9 }).length; sum.afterGz += gzipSync(after, { level: 9 }).length;
  console.log(`| ${f} | ${a.type}/${a.depth} to ${b.type}/${b.depth} | ${colours.size} | ${before.length} | ${after.length} | ${gzipSync(before, { level: 9 }).length} | ${gzipSync(after, { level: 9 }).length} | ${diff} |`);
}
console.log(`| total (${names.length} files) | | | ${sum.before} | ${sum.after} | ${sum.beforeGz} | ${sum.afterGz} | ${bad} |`);
console.log(bad === 0 ? '\nAll pixels are identical.' : `\n${bad} pixels differ.`);
process.exit(bad === 0 ? 0 : 1);
