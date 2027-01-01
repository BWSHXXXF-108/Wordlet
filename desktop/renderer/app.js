(() => {
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => Array.from(r.querySelectorAll(s));
  const I = window.ICON;
  const view = $('#view'), scroller = $('#scroll');
  const TABS = ['home', 'history', 'settings'];
  const LABEL = { home: 'Home', history: 'History', settings: 'Settings' };
  const SIZES = [46, 54, 62], IDLE = [0.28, 0.45, 0.75];
  let S = null, tab = 'home', hist = [], filter = '';
  // History renders in pages (like Android): hundreds of glass rows at once
  // would jank the tab transition.
  let histShown = 30;
  let sheetOpen = false, sheetClosing = false, ctl = null;

  const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const cap = w => w.charAt(0).toUpperCase() + w.slice(1);
  const ago = t => {
    const m = Math.floor((Date.now() - t) / 60000);
    if (m < 1) return 'just now'; if (m < 60) return m + ' min ago'; if (m < 1440) return Math.floor(m / 60) + ' h ago';
    if (m < 2880) return 'yesterday'; return Math.floor(m / 1440) + ' days ago';
  };
  const toast = msg => {
    const t = $('#toast'); t.textContent = msg; t.classList.add('show');
    clearTimeout(toast.t); toast.t = setTimeout(() => t.classList.remove('show'), 3600);
  };
  // ───────── appearance: Light / Dark base + accent hue ─────────
  // The hue is a shift in degrees from the default blue (0), like Hue/Saturation
  // in After Effects. The whole palette moves together: accents, base surfaces,
  // text tints, background and artwork. Search results are web content and stay.
  const clampHue = v => Math.max(-180, Math.min(180, Math.round(Number(v) || 0)));
  let hue = 0, hueDragging = false, hueTimer = null, hueTween = null, hueResetTimer = null;
  const hueName = v => {
    const h = ((216 + v) % 360 + 360) % 360;
    return h < 15 || h >= 345 ? 'Red' : h < 45 ? 'Orange' : h < 70 ? 'Amber' : h < 95 ? 'Lime' :
      h < 150 ? 'Green' : h < 175 ? 'Teal' : h < 200 ? 'Cyan' : h < 235 ? 'Blue' :
      h < 260 ? 'Violet' : h < 290 ? 'Purple' : h < 320 ? 'Magenta' : 'Pink';
  };
  const hueLabel = v => v === 0 ? 'Default blue' : (v > 0 ? '+' : '\u2212') + Math.abs(v) + '\u00B0 \u00B7 ' + hueName(v);
  function paintHue() {
    const slider = $('#hue'); if (!slider) return;
    if (!hueDragging) slider.value = hue;
    slider.setAttribute('aria-valuetext', hueLabel(hue));
    $('#hue-val').textContent = hueLabel(hue);
    $('#hue-reset').disabled = hue === 0;
  }
  function applyHue(v) {
    hue = clampHue(v);
    document.documentElement.style.setProperty('--hue', hue);
    document.documentElement.classList.toggle('accent-bright', window.accentIsBright(hue));
    paintHue();
  }
  const saveHue = () => { clearTimeout(hueTimer); hueTimer = null; if (S) S.settings.accentHue = hue; window.api.setSetting('accentHue', hue); };
  // While dragging, update the other windows (bubble, search panel) live, but
  // don't write the settings file on every pixel of the drag.
  const saveHueSoon = () => { if (!hueTimer) hueTimer = setTimeout(saveHue, 120); };
  function resetHue() {
    if (hue === 0) return;
    cancelAnimationFrame(hueTween);
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) { applyHue(0); saveHue(); return; }
    const from = hue, t0 = performance.now();
    const finish = () => { clearTimeout(hueResetTimer); hueResetTimer = null; hueTween = null; applyHue(0); saveHue(); };
    const step = now => {
      const k = Math.min(1, (now - t0) / 380);
      applyHue(from * (1 - (1 - Math.pow(1 - k, 3))));
      if (k < 1) { hueTween = requestAnimationFrame(step); saveHueSoon(); }
      else finish();
    };
    hueTween = requestAnimationFrame(step);
    // If the window is hidden mid-reset, animation frames pause; still land on blue.
    clearTimeout(hueResetTimer);
    hueResetTimer = setTimeout(() => { cancelAnimationFrame(hueTween); finish(); }, 600);
  }
  const applyTheme = () => {
    document.documentElement.dataset.theme = S.theme;
    // A state echo must not fight the slider mid-drag or mid-reset.
    if (!hueDragging && !hueTween) applyHue(S.settings.accentHue);
  };

  // ───────── navigation ─────────
  $$('#nav button').forEach(b => { b.innerHTML = I[b.dataset.tab] + '<span>' + LABEL[b.dataset.tab] + '</span>'; b.addEventListener('click', () => go(b.dataset.tab)); });
  function paintNav() { $('#nav').style.setProperty('--i', TABS.indexOf(tab)); $$('#nav button').forEach(b => b.classList.toggle('on', b.dataset.tab === tab)); }
  function go(t) { if (t === tab) return; tab = t; filter = ''; histShown = 30; paintNav(); render(true); }

  // ───────── rows & pieces ─────────
  const rowHTML = (e, del) =>
    '<div class="row glass" data-w="' + esc(e.word) + '"><div class="t"><div class="w">' + esc(cap(e.word)) + '</div><div class="m">' +
    ago(e.last) + (e.count > 1 ? '  ·  looked up ' + e.count + ' times' : '') + '</div></div>' +
    '<div class="side' + (del ? ' del' : '') + '" title="' + (del ? 'Remove' : '') + '">' + (del ? I.close : I.arrow) + '</div></div>';
  const emptyHTML = (t, b) => '<div class="empty glass"><div class="ico">' + I.search + '</div><b>' + t + '</b><span>' + b + '</span></div>';
  const seg = (id, labels, idx) =>
    '<div class="seg" id="' + id + '" style="--n:' + labels.length + ';--i:' + idx + '"><i></i>' +
    labels.map((l, k) => '<button class="' + (k === idx ? 'on' : '') + '">' + l + '</button>').join('') + '</div>';

  // ───────── screens ─────────
  function homeHTML() {
    const d = new Date(); d.setHours(0, 0, 0, 0);
    const today = hist.filter(e => e.last >= d.getTime()).length;
    return (
      '<div class="toprow"><img src="assets/logo.png" alt=""><div class="name">Wordlet</div><div class="chip" id="chip"><i></i><span>Idle</span></div></div>' +
      '<div class="searchbar"><input id="q" placeholder="Search a word or phrase" spellcheck="false" autocomplete="off"><button id="go" title="Search">' + I.search + '</button></div>' +
      '<button class="refine-entry glass" id="refine-entry"><span class="badge grad-btn">\u270E</span><span class="t"><b>Refine a message</b><span>Fix or translate a draft with AI Mode \u2014 no bubble needed.</span></span><span class="chev">\u203A</span></button>' +
      '<h1 class="title">Any word, answered<br>right where you are.</h1>' +
      '<p class="sub">Switch it on, then tap the bubble over any video, manga or page.</p>' +
      '<div class="pb" id="pb" role="button" aria-label="Turn the floating bubble on or off"><img class="off" src="assets/pb_off.png" alt=""><img class="on" src="assets/pb_on.png" alt=""><div class="comet"></div><div class="burst"></div></div>' +
      '<div class="state" id="st">Tap to start</div><div class="state-sub" id="sts"></div>' +
      '<div class="stats"><div class="stat glass"><b>' + hist.length + '</b><span>Saved words</span></div><div class="stat glass"><b>' + today + '</b><span>Looked up today</span></div></div>' +
      '<div class="rhead"><h3>Recent words</h3>' + (hist.length ? '<a id="seeall">See all</a>' : '') + '</div>' +
      (hist.length ? hist.slice(0, 3).map(e => rowHTML(e, false)).join('') : emptyHTML('No words yet', 'Words you look up with the bubble are saved here.'))
    );
  }
  function historyHTML() {
    return (
      '<div class="hhead"><div class="tt"><h2>History</h2><p>' + (hist.length ? hist.length + ' saved words' : 'No words yet') + '</p></div>' +
      (hist.length ? '<button class="clear" id="clear">Clear all</button>' : '') + '</div>' +
      (hist.length ? '<div class="filter glass">' + I.search + '<input id="flt" placeholder="Filter your words" spellcheck="false" autocomplete="off"></div>' : '') +
      '<div id="list" style="margin-top:6px"></div>'
    );
  }
  function fillList() {
    const box = $('#list'); if (!box) return;
    const q = filter.trim().toLowerCase();
    const shown = q ? hist.filter(e => e.word.indexOf(q) >= 0) : hist;
    box.innerHTML = shown.length ? shown.slice(0, histShown).map(e => rowHTML(e, true)).join('') +
      (shown.length > histShown ? '<button class="showmore" id="showmore">Show more (' + (shown.length - histShown) + ' more)</button>' : '')
      : (hist.length ? emptyHTML('No match', 'None of your saved words match that.') : emptyHTML('Nothing here yet', 'Tap the bubble, look up a word, and it will appear here.'));
    const sm = $('#showmore');
    if (sm) sm.addEventListener('click', () => { histShown += 30; fillList(); });
  }
  function settingsHTML() {
    const st = S.settings;
    return (
      '<div class="hhead"><div class="tt"><h2>Settings</h2><p>Make Wordlet feel like yours.</p></div></div>' +
      '<div class="sec">APPEARANCE</div><div class="card glass"><h4>Theme</h4><p>Dark is the default. Auto follows Windows.</p>' + seg('s-theme', ['Dark', 'Light', 'Auto'], ['dark', 'light', 'auto'].indexOf(st.theme)) + '</div>' +
      '<div class="card glass"><div class="huehead"><div class="t"><h4>App Customization</h4><p>Shift the whole colour palette \u2014 background, artwork and accents together.</p></div>' +
      '<span class="hueval" id="hue-val">' + hueLabel(hue) + '</span></div>' +
      '<div class="huewrap"><input type="range" id="hue" min="-180" max="180" step="1" value="' + hue + '" aria-label="Accent hue shift" title="Double-click to reset to blue"><i class="tick"></i></div>' +
      '<div class="huerow"><span>\u2212180\u00B0</span><button class="huereset" id="hue-reset"' + (hue === 0 ? ' disabled' : '') + '>Reset to blue</button><span>+180\u00B0</span></div></div>' +
      '<div class="sec">MESSAGE REFINER</div><div class="card glass"><h4>Refine prompt</h4><p>Sent to Google AI Mode to set up each Refine chat. Click Edit to change it.</p>' +
      '<textarea class="refine-editor locked" id="refine-editor" rows="7" spellcheck="false" readonly>' + esc(window.refinePromptOf(st)) + '</textarea>' +
      '<div class="btnrow"><button class="pbtn grad-btn" id="refine-edit">Edit prompt</button><button class="pbtn" id="refine-restore">Restore default</button></div></div>' +
      '<div class="sec">FLOATING BUBBLE</div><div class="card glass"><div class="prevrow"><div class="t"><h4>Preview</h4><p>How the bubble looks while you read.</p></div>' +
      '<div class="stage"><div id="prev"><img src="assets/logo.png" alt=""></div></div></div>' +
      '<div class="lbl">Idle visibility</div>' + seg('s-idle', ['Faint', 'Subtle', 'Clear'], st.idle) +
      '<div class="lbl">Size</div>' + seg('s-size', ['Small', 'Medium', 'Large'], st.size) + '</div>' +
      '<div class="sec">BACKUP</div><div class="card glass"><h4>Word history</h4><p>Save your word history to a file, or bring it back from one. Importing never creates duplicates. The file works with the Android app too.</p>' +
      '<div class="btnrow"><button class="pbtn grad-btn" id="exp">Export</button><button class="pbtn grad-btn" id="imp">Import</button></div></div>' +
      '<div class="sec">KEEP IT RUNNING</div><div class="card glass"><div class="swrow"><div class="t"><h4>Start with Windows</h4><p>Wordlet waits quietly in the tray, and your bubble is ready when you sign in. Closing this window keeps it running.</p></div>' +
      '<label class="switch"><input type="checkbox" id="startup"' + (st.openAtLogin ? ' checked' : '') + '><span></span></label></div></div>' +
      '<div class="about">Designed &amp; built by<b>VYOM DIXIT</b>Wordlet ' + esc(S.version) + '</div>'
    );
  }
  function paintPreview() {
    const p = $('#prev'); if (!p) return;
    const px = SIZES[S.settings.size] + 6;
    p.style.width = p.style.height = px + 'px'; p.style.opacity = IDLE[S.settings.idle];
  }

  // ───────── bubble power button ─────────
  function bindState(on, animate) {
    const pb = $('#pb'); if (!pb) return;
    const was = pb.classList.contains('lit');
    pb.classList.toggle('lit', on);
    if (animate && on && !was) { pb.classList.remove('ignite'); void pb.offsetWidth; pb.classList.add('ignite'); }
    $('#st').textContent = on ? 'Wordlet is active' : 'Tap to start';
    $('#sts').textContent = on ? 'The bubble is floating over your apps.' : 'Turns on the floating bubble over your apps.';
    const c = $('#chip'); c.classList.toggle('on', on); c.lastChild.textContent = on ? 'Active' : 'Idle';
  }

  // ───────── render ─────────
  async function render(animate) {
    hist = await window.api.history.list();
    view.innerHTML = tab === 'home' ? homeHTML() : tab === 'history' ? historyHTML() : settingsHTML();
    if (tab === 'history') fillList();
    bind();
    scroller.scrollTop = 0;
    if (animate) Array.from(view.children).forEach((el, i) => { el.style.animationDelay = (i * 40) + 'ms'; el.classList.add('rise'); });
  }
  function bind() {
    if (tab === 'home') {
      bindState(S.settings.bubbleOn, false);
      $('#pb').addEventListener('click', async () => { const on = await window.api.toggleBubble(); bindState(on, true); });
      const submit = () => { const q = $('#q'); const v = q.value.trim(); if (v) { q.value = ''; q.blur(); showResult(v); } };
      $('#go').addEventListener('click', submit);
      $('#q').addEventListener('keydown', e => { if (e.key === 'Enter') submit(); });
      const sa = $('#seeall'); if (sa) sa.addEventListener('click', () => go('history'));
      $('#refine-entry').addEventListener('click', showRefine);
    }
    if (tab === 'history') {
      const f = $('#flt'); if (f) f.addEventListener('input', () => { filter = f.value; histShown = 30; fillList(); });
      const c = $('#clear');
      if (c) c.addEventListener('click', async () => { if (await askConfirm('Clear history?', 'This removes every saved word.', 'Clear')) { await window.api.history.clear(); render(true); } });
    }
    if (tab === 'settings') bindSettings();
  }
  async function onRows(e) {
    const row = e.target.closest('.row'); if (!row) return;
    const w = row.dataset.w;
    if (e.target.closest('.del')) {
      row.style.transition = 'opacity .18s, transform .18s'; row.style.opacity = 0; row.style.transform = 'translateX(30px)';
      await new Promise(r => setTimeout(r, 180));
      await window.api.history.remove(w);
      hist = await window.api.history.list();
      if (!hist.length) render(false); else { fillList(); const p = view.querySelector('.hhead p'); if (p) p.textContent = hist.length + ' saved words'; }
    } else showResult(w);
  }
  view.addEventListener('click', onRows);
  function bindSettings() {
    const wire = (id, fn) => {
      const el = $('#' + id);
      el.addEventListener('click', e => {
        const b = e.target.closest('button'); if (!b) return;
        const idx = Array.from(el.querySelectorAll('button')).indexOf(b);
        el.style.setProperty('--i', idx);
        el.querySelectorAll('button').forEach((x, k) => x.classList.toggle('on', k === idx));
        fn(idx);
      });
    };
    wire('s-theme', i => window.api.setSetting('theme', ['dark', 'light', 'auto'][i]));
    const slider = $('#hue');
    slider.addEventListener('input', () => { cancelAnimationFrame(hueTween); hueTween = null; clearTimeout(hueResetTimer); hueResetTimer = null; hueDragging = true; applyHue(slider.value); saveHueSoon(); });
    slider.addEventListener('change', () => { hueDragging = false; applyHue(slider.value); saveHue(); });
    slider.addEventListener('dblclick', resetHue);
    $('#hue-reset').addEventListener('click', resetHue);
    paintHue();
    wire('s-idle', i => { S.settings.idle = i; paintPreview(); window.api.setSetting('idle', i); });
    wire('s-size', i => { S.settings.size = i; paintPreview(); window.api.setSetting('size', i); });
    paintPreview();
    const editor = $('#refine-editor'), editBtn = $('#refine-edit');
    let editing = false;
    const lockEditor = () => {
      editing = false;
      editor.readOnly = true;
      editor.classList.add('locked');
      editBtn.textContent = 'Edit prompt';
    };
    editBtn.addEventListener('click', async () => {
      if (!editing) {
        editing = true;
        editor.readOnly = false;
        editor.classList.remove('locked');
        editBtn.textContent = 'Save prompt';
        editor.focus();
        editor.setSelectionRange(editor.value.length, editor.value.length);
      } else {
        const v = editor.value.trim() || window.DEFAULT_REFINE_PROMPT;
        editor.value = v;
        // Store the default as "no custom prompt" so future default
        // updates reach this install without another migration.
        const stored = (v === window.DEFAULT_REFINE_PROMPT || v === window.LEGACY_DEFAULT_REFINE_PROMPT) ? '' : v;
        S.settings.refinePrompt = stored;
        await window.api.setSetting('refinePrompt', stored);
        lockEditor();
        toast('Refine prompt saved. New chats will use it.');
      }
    });
    $('#refine-restore').addEventListener('click', async () => {
      editor.value = window.DEFAULT_REFINE_PROMPT;
      S.settings.refinePrompt = '';
      await window.api.setSetting('refinePrompt', '');
      lockEditor();
      toast('Default refine prompt restored.');
    });
    $('#startup').addEventListener('change', e => window.api.setSetting('openAtLogin', e.target.checked));
    $('#exp').addEventListener('click', async () => {
      const r = await window.api.history.export();
      if (r.ok) toast('Saved ' + r.count + ' words.');
      else if (r.empty) toast('Nothing to export yet.');
      else if (!r.canceled) toast('Export failed. Try a different folder.');
    });
    $('#imp').addEventListener('click', async () => {
      const r = await window.api.history.import();
      if (r.ok) toast(r.added + ' new, ' + r.updated + ' updated, ' + r.unchanged + ' already there' + (r.invalid ? ', ' + r.invalid + ' skipped' : ''));
      else if (r.error === 'format') toast("That doesn't look like a Wordlet history file.");
      else if (r.error === 'big') toast('That file is too large.');
      else if (!r.canceled) toast("Couldn't read that file.");
    });
  }

  // ───────── in-app result window ─────────
  const sheet = $('#sheet');
  function showSheet(configure) {
    if (sheetOpen) { configure(ctl); return; }
    sheetOpen = true; sheet.hidden = false;
    if (!ctl) ctl = window.createResultPanel($('#rp'), closeSheet);
    ctl.setSettings(S.settings);
    void sheet.offsetWidth;
    requestAnimationFrame(() => sheet.classList.add('open'));
    configure(ctl);
  }
  function showResult(word) { showSheet(c => c.search(word)); }
  function showRefine() { showSheet(c => c.openRefine()); }
  function closeSheet() {
    if (!sheetOpen || sheetClosing) return;
    sheetClosing = true; sheet.classList.remove('open');
    setTimeout(() => { sheet.hidden = true; sheetOpen = false; sheetClosing = false; if (tab !== 'settings') render(false); }, 250);
  }
  $('#sheet .scrim').addEventListener('click', closeSheet);
  document.addEventListener('keydown', e => { if (e.key === 'Escape' && sheetOpen && ctl) ctl.goBackOrClose(); });

  function askConfirm(title, msg, okLabel) {
    return new Promise(res => {
      const m = document.createElement('div'); m.className = 'modal';
      m.innerHTML = '<div class="box glass"><h4>' + title + '</h4><p>' + msg + '</p><div class="btnrow"><button class="pbtn">Cancel</button><button class="pbtn ok">' + okLabel + '</button></div></div>';
      const done = v => { m.remove(); res(v); };
      m.querySelector('.ok').addEventListener('click', () => done(true));
      m.querySelector('.pbtn').addEventListener('click', () => done(false));
      m.addEventListener('click', e => { if (e.target === m) done(false); });
      document.body.appendChild(m);
    });
  }

  // ───────── events from the app ─────────
  window.api.on('state', s => { S = s; if (ctl) ctl.setSettings(s.settings); applyTheme(); if (tab === 'home') bindState(s.settings.bubbleOn, true); if (tab === 'settings') paintPreview(); });
  window.api.on('history:changed', () => { if (!sheetOpen && tab !== 'settings') render(false); });

  window.api.state().then(s => { S = s; applyTheme(); paintNav(); render(true); });
})();
