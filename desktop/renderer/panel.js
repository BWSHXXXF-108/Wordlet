(() => {
  const stage = document.getElementById('stage'), rp = document.getElementById('rp');
  let margin = 24, closing = false;
  const ctl = window.createResultPanel(rp, close);
  // Closing: shrink into the bubble, and only then tell the app to hide the window.
  function close() {
    if (closing || !stage.classList.contains('open')) return;
    closing = true;
    stage.classList.remove('open'); stage.classList.add('closing');
    setTimeout(() => { closing = false; window.api.panel.hidden(); }, 260);
  }
  window.api.on('panel:prepare', d => {
    margin = d.margin || 24;
    document.documentElement.dataset.theme = d.theme;
    stage.classList.remove('open', 'closing'); closing = false;
    rp.style.transformOrigin = (d.ox - margin) + 'px ' + (d.oy - margin) + 'px';
    void rp.offsetWidth;
    setTimeout(() => { window.api.panel.prepared(); ctl.focus(); }, 40);
  });
  window.api.on('panel:open', () => requestAnimationFrame(() => requestAnimationFrame(() => stage.classList.add('open'))));
  window.api.on('panel:request-close', close);
  window.api.on('state', s => { document.documentElement.dataset.theme = s.theme; });
  document.addEventListener('keydown', e => { if (e.key === 'Escape') ctl.goBackOrClose(); });
  window.api.state().then(s => { document.documentElement.dataset.theme = s.theme; });
})();
