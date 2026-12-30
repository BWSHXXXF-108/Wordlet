'use strict';
const fs = require('fs');
const path = require('path');

const MAX_WORDS = 20000;
const norm = w => String(w || '').trim().toLowerCase().replace(/\s+/g, ' ');

// Settings + word history on disk. The backup file format is identical to the Android app's.
class Store {
  constructor(dir) {
    this.dir = dir;
    try { fs.mkdirSync(dir, { recursive: true }); } catch (e) { /* ignore */ }
    this.fSet = path.join(dir, 'settings.json');
    this.fHis = path.join(dir, 'history.json');
    this.settings = Object.assign(
      { theme: 'dark', accentHue: 0, idle: 1, size: 1, bubbleOn: false, openAtLogin: false, bx: -1, by: -1, refinePrompt: '', refinePromptVersion: 0, lastPanelTab: 0 },
      this._read(this.fSet, {})
    );
    const h = this._read(this.fHis, {});
    this.items = Array.isArray(h.items) ? h.items : [];
  }
  _read(f, d) { try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch (e) { return d; } }
  _saveSettings() { try { fs.writeFileSync(this.fSet, JSON.stringify(this.settings)); } catch (e) { /* ignore */ } }
  _saveHistory() { try { fs.writeFileSync(this.fHis, JSON.stringify({ items: this.items })); } catch (e) { /* ignore */ } }
  get(k) { return this.settings[k]; }
  set(k, v) { this.settings[k] = v; this._saveSettings(); }

  list() {
    return this.items.slice().sort((a, b) => b.t - a.t).map(e => ({ word: e.w, count: e.c, last: e.t }));
  }
  add(raw) {
    const w = norm(raw);
    if (!w || w.length > 120) return null;
    const i = this.items.findIndex(x => x.w === w);
    const rec = { w, c: (i >= 0 ? this.items[i].c : 0) + 1, t: Date.now() };
    if (i >= 0) this.items[i] = rec; else this.items.push(rec);
    this._saveHistory();
    return rec;
  }
  remove(word) {
    const w = norm(word);
    this.items = this.items.filter(x => x.w !== w);
    this._saveHistory();
  }
  clear() { this.items = []; this._saveHistory(); }

  exportJson() {
    const words = this.list().map(e => ({ w: e.word, c: e.count, t: e.last }));
    return JSON.stringify({ app: 'Wordlet', format: 1, exported: Date.now(), count: words.length, words }, null, 2);
  }

  // Merge a backup: no duplicates, counts never go down, newest time wins. Returns null if not a Wordlet backup.
  importAny(text) {
    const body = String(text || '').replace(/^\uFEFF/, '').trim();
    if (!body.startsWith('{') || body.indexOf('\u0000') >= 0) return null;
    let doc;
    try { doc = JSON.parse(body); } catch (e) { return null; }
    if (!doc || !Array.isArray(doc.words)) return null;
    const now = Date.now();
    const incoming = [];
    let invalid = 0;
    doc.words.forEach((o, i) => {
      const w = o && typeof o.w === 'string' ? norm(o.w) : '';
      if (!w || w.length > 120) { invalid++; return; }
      const c = Math.min(1000000, Math.max(1, parseInt(o.c, 10) || 1));
      const rawT = Number(o.t);
      const t = rawT > 0 && rawT <= now + 86400000 ? Math.floor(rawT) : now - i * 60000;
      incoming.push({ w, c, t });
    });
    if (!incoming.length) return null;
    const index = new Map();
    this.items.forEach((e, i) => index.set(norm(e.w), i));
    let added = 0, updated = 0, unchanged = 0;
    for (const inc of incoming) {
      const pos = index.get(inc.w);
      if (pos === undefined) {
        if (this.items.length >= MAX_WORDS) { invalid++; continue; }
        this.items.push({ w: inc.w, c: inc.c, t: inc.t });
        index.set(inc.w, this.items.length - 1);
        added++;
      } else {
        const cur = this.items[pos];
        const c = Math.max(cur.c, inc.c), t = Math.max(cur.t, inc.t);
        if (c !== cur.c || t !== cur.t) { this.items[pos] = { w: cur.w, c, t }; updated++; } else unchanged++;
      }
    }
    this._saveHistory();
    return { added, updated, unchanged, invalid };
  }
}
module.exports = { Store, norm };
