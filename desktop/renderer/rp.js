// Search window logic shared by the floating window and the in-app window.
window.createResultPanel = function (root, onClose) {
  const I = window.ICON;
  root.innerHTML =
    '<div class="rp-head"><img src="assets/logo.png" alt=""><span>Wordlet</span><button class="rp-x" title="Close (Esc)">' + I.close + '</button></div>' +
    '<div class="rp-bar"><button class="rp-back" hidden title="Back">' + I.back + '</button><span class="rp-si">' + I.search + '</span>' +
    '<input class="rp-in" placeholder="Type a word or phrase" spellcheck="false" autocomplete="off">' +
    '<button class="rp-go grad-btn" title="Search">' + I.arrow + '</button></div>' +
    '<div class="rp-prog"><i></i></div>' +
    '<div class="rp-box"><webview class="rp-web" src="about:blank" partition="persist:wordlet-web" ' +
    'useragent="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"></webview>' +
    '<div class="rp-hint">' + I.search + '<p>Type a word to see what it means</p></div></div>';
  const q = s => root.querySelector(s);
  const input = q('.rp-in'), web = q('.rp-web'), box = q('.rp-box'), bar = q('.rp-prog i'), back = q('.rp-back'), hint = q('.rp-hint p');
  const live = typeof web.loadURL === 'function';
  let ready = false, timer = null, retries = 0, tok = 0, curUrl = '', curQ = '';
  web.addEventListener('dom-ready', () => { ready = true; });
  const nav = () => { try { back.hidden = !web.canGoBack(); } catch (e) { back.hidden = true; } };
  web.addEventListener('did-navigate', nav);
  web.addEventListener('did-navigate-in-page', nav);
  web.addEventListener('did-start-loading', () => {
    clearTimeout(timer);
    bar.style.transition = 'none'; bar.style.opacity = '1'; bar.style.width = '6%';
    void bar.offsetWidth;
    bar.style.transition = 'width 2.4s cubic-bezier(.1,.7,.2,1)'; bar.style.width = '82%';
  });
  web.addEventListener('did-stop-loading', () => {
    bar.style.transition = 'width .25s ease'; bar.style.width = '100%';
    timer = setTimeout(() => { bar.style.transition = 'opacity .3s'; bar.style.opacity = '0'; }, 260);
    nav();
    try { if (web.getURL().indexOf('/search') >= 0) scheduleCheck(); } catch (e) { /* ignore */ }
  });
  web.addEventListener('did-fail-load', e => {
    if (e.isMainFrame && e.errorCode !== -3) {
      hint.textContent = "Can't reach Google. Check your connection and try again.";
      box.classList.remove('has'); box.classList.add('err');
    }
  });

  // Google sometimes answers a first search with "Can't generate an AI overview right now".
  // When that happens, repeat the search the way Google's own search button does.
  function scheduleCheck() {
    if (retries <= 0) return;
    const t = ++tok;
    [1600, 3400].forEach(d => setTimeout(() => { if (t === tok && retries > 0) inspect(); }, d));
  }
  async function inspect() {
    try {
      const r = await web.executeJavaScript("(function(){var t=document.body?document.body.innerText:'';return t.indexOf('generate an AI overview')>=0?'fail':'ok';})()");
      if (r === 'fail' && retries > 0) retry();
    } catch (e) { /* ignore */ }
  }
  async function retry() {
    retries--; tok++;
    const js = "(function(){var f=document.querySelector('form[action=\"/search\"]');if(!f)return 'none';" +
      "var i=f.querySelector('[name=q]');if(i&&!i.value){i.value=" + JSON.stringify('define ' + curQ) + ";}f.submit();return 'form';})()";
    try { const r = await web.executeJavaScript(js); if (r === 'none') web.loadURL(curUrl); }
    catch (e) { try { web.loadURL(curUrl); } catch (e2) { /* ignore */ } }
  }

  function search(raw) {
    const word = String(raw || '').trim();
    if (!word) return;
    window.api.history.add(word);
    input.value = word;
    box.classList.remove('err'); box.classList.add('has');
    hint.textContent = 'Type a word to see what it means';
    const url = 'https://www.google.com/search?hl=en&q=' + encodeURIComponent('define ' + word);
    curQ = word; curUrl = url; retries = 2; tok++;
    if (live && ready) web.loadURL(url).catch(() => {}); else web.setAttribute('src', url);
    input.blur();
  }
  q('.rp-go').addEventListener('click', () => search(input.value));
  input.addEventListener('keydown', e => { if (e.key === 'Enter') search(input.value); });
  q('.rp-x').addEventListener('click', () => onClose());
  back.addEventListener('click', () => { try { web.goBack(); } catch (e) { /* ignore */ } });
  return {
    search,
    focus() { setTimeout(() => { input.focus(); input.select(); }, 60); },
    goBackOrClose() { try { if (box.classList.contains('has') && web.canGoBack()) { web.goBack(); return; } } catch (e) { /* ignore */ } onClose(); }
  };
};
