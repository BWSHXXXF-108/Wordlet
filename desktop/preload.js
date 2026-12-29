'use strict';
const { contextBridge, ipcRenderer } = require('electron');
const send = (ch, d) => ipcRenderer.send(ch, d);
const inv = (ch, ...a) => ipcRenderer.invoke(ch, ...a);
contextBridge.exposeInMainWorld('api', {
  state: () => inv('app:state'),
  setSetting: (k, v) => inv('settings:set', k, v),
  toggleBubble: () => inv('bubble:toggle'),
  clipboard: { read: () => inv('clipboard:read'), write: t => inv('clipboard:write', t) },
  history: {
    list: () => inv('history:list'),
    add: w => inv('history:add', w),
    remove: w => inv('history:remove', w),
    clear: () => inv('history:clear'),
    export: () => inv('history:export'),
    import: () => inv('history:import')
  },
  bubble: { down: () => send('bubble:down'), move: (dx, dy) => send('bubble:move', { dx, dy }), up: moved => send('bubble:up', !!moved) },
  panel: { prepared: () => send('panel:prepared'), hidden: () => send('panel:hidden') },
  on: (ch, cb) => {
    const f = (_e, d) => cb(d);
    ipcRenderer.on(ch, f);
    return () => ipcRenderer.removeListener(ch, f);
  }
});
