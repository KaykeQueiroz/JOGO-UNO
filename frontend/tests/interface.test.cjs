const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { resolve } = require('node:path');
const vm = require('node:vm');
const { webcrypto } = require('node:crypto');

const root = resolve(__dirname, '..');
const html = readFileSync(resolve(root, 'index.html'), 'utf8');
const scripts = ['animations.js', 'app.js'].map(file => readFileSync(resolve(root, file), 'utf8'));
const saved = { token: 'sessao-teste', room: 'ABC123', playerId: 'admin' };
const waiting = () => ({ room: saved.room, phase: 'WAITING', version: 1, ownerId: 'admin',
  players: [{ id: 'admin', name: 'Admin', count: 0 }, { id: 'guest', name: 'Convidado', count: 0 }],
  hand: [], top: null, color: 'red', turnId: null, direction: 1, deckCount: 0,
  winnerId: null, drawnCardId: null, uno: false, playableIds: [], canDraw: false, canPass: false, history: [] });
const playing = () => ({ ...waiting(), phase: 'PLAYING', version: 2, turnId: 'admin',
  top: { id: 'top', color: 'red', value: '8' }, hand: [{ id: 'last', color: 'red', value: '5' }],
  playableIds: ['last'], deckCount: 99,
  players: [{ id: 'admin', name: 'Admin', count: 1 }, { id: 'guest', name: 'Convidado', count: 7 }] });
const victory = () => ({ ...playing(), phase: 'FINISHED', version: 3, turnId: null,
  winnerId: 'admin', hand: [], playableIds: [], top: { id: 'last', color: 'red', value: '5' },
  players: [{ id: 'admin', name: 'Admin', count: 0 }, { id: 'guest', name: 'Convidado', count: 7 }] });
const response = (data, status = 200) => ({ ok: status < 400, status, json: async () => data });

// DOM mínimo para executar os scripts reais sem dependências externas.
async function browser({ initial = waiting(), session = saved, reducedMotion = true, fetch } = {}) {
  const animations = [];
  class Element {
    constructor() {
      this.children = []; this.className = ''; this.dataset = {}; this.hidden = false;
      this.value = ''; this.textContent = ''; this.open = false; this.openCount = 0; this.listeners = {};
      this.style = { setProperty() {} };
      this.classList = {
        contains: name => this.className.split(' ').includes(name),
        add: name => { if (!this.classList.contains(name)) this.className += ' ' + name; },
        remove: name => { this.className = this.className.split(' ').filter(part => part !== name).join(' '); },
        toggle: (name, on) => on ? this.classList.add(name) : this.classList.remove(name)
      };
    }
    append(...children) { this.children.push(...children); children.forEach(child => { child.parent = this; }); }
    replaceChildren(...children) { this.children = []; this.append(...children); }
    setAttribute(name, value) { this[name] = value; }
    get lastElementChild() { return this.children.at(-1); }
    querySelector(selector) { return this.children.find(child => child.classList.contains(selector.slice(1))); }
    addEventListener(name, fn) { this.listeners[name] = fn; }
    showModal() { this.open = true; this.openCount++; }
    close() { if (this.open) { this.open = false; this.listeners.close?.(); } }
    getBoundingClientRect() { return { left: 10, top: 10, width: 80, height: 120 }; }
    getAnimations() { return []; }
    get clientHeight() { return 320; }
    animate(frames, options) { animations.push({ frames, options }); return { finished: Promise.resolve() }; }
    remove() { if (this.parent) this.parent.children = this.parent.children.filter(child => child !== this); }
  }
  const elements = Object.fromEntries([...html.matchAll(/id="([^"]+)"/g)].map(match => [match[1], new Element()]));
  const selectors = Object.fromEntries(['.mode', '.player', '.player .avatar'].map(key => [key, new Element()]));
  for (const [id, className] of [['setup-form', 'primary'], ['colors', 'color-options'], ['winner-dialog', 'trophy']]) {
    const child = new Element(); child.className = className; elements[id].append(child);
  }
  const storage = new Map(session ? [['uno-session', JSON.stringify(session)]] : []);
  const timers = new Map(); let timerId = 0;
  const streams = [];
  class EventSource {
    static CLOSED = 2;
    constructor() { this.readyState = 0; streams.push(this); }
    close() { this.readyState = 2; }
    async emit(state) { this.readyState = 1; await this.onmessage?.({ data: JSON.stringify(state) }); }
    fail() { this.readyState = 0; this.onerror?.(); }
  }
  const calls = [];
  const context = vm.createContext({ console, crypto: webcrypto, URLSearchParams, AbortController, TypeError,
    document: { getElementById: id => elements[id], createElement: () => new Element(),
      querySelector: selector => selectors[selector], body: new Element() },
    window: { matchMedia: () => ({ matches: reducedMotion }) }, EventSource,
    sessionStorage: { getItem: key => storage.get(key) || null, setItem: (key, value) => storage.set(key, value), removeItem: key => storage.delete(key) },
    setTimeout: (fn, delay) => { timers.set(++timerId, { fn, delay }); return timerId; },
    clearTimeout: id => timers.delete(id),
    fetch: async (path, options) => { calls.push({ path, options }); return fetch ? fetch(path, options) : response(initial); }
  });
  scripts.forEach(script => vm.runInContext(script, context));
  const run = code => vm.runInContext(code, context);
  const flush = async () => { for (let index = 0; index < 40; index++) await Promise.resolve(); };
  await flush();
  return { elements, storage, streams, calls, animations, run, flush, timers,
    retry: async () => { const entry = [...timers.entries()].find(([, timer]) => timer.delay === 3000);
      assert.ok(entry, 'reconexão foi agendada'); timers.delete(entry[0]); entry[1].fn(); await flush(); } };
}

test('entrada sem nome preenchido e menu de acordo com fase e administrador', async () => {
  assert.doesNotMatch(html.match(/<input id="name"[^>]+>/)[0], /value=/);
  const b = await browser();
  assert.equal(b.elements['new-game'].hidden, false);
  await b.streams[0].emit(playing());
  assert.equal(b.elements['new-game'].hidden, true);
  assert.equal(b.elements['game-menu'].hidden, false);
  assert.equal(b.elements['end-game'].hidden, false);
  b.elements['game-menu'].onclick();
  assert.equal(b.elements['menu-dialog'].open, true);
  b.elements.rules.onclick();
  assert.equal(b.elements['rules-dialog'].open, true);
  const guest = await browser({ initial: playing(), session: { ...saved, playerId: 'guest' } });
  assert.equal(guest.elements['end-game'].hidden, true);
});

test('encerrar não celebra vitória e resposta perdida repete o mesmo pedido', async () => {
  let ended = false;
  const b = await browser({ initial: playing(), fetch: async (path) => {
    if (path === '/api/actions' && !ended) { ended = true; throw new TypeError('Failed to fetch'); }
    return response(ended ? { ...playing(), phase: 'FINISHED', version: 3, turnId: null, playableIds: [] } : playing());
  } });
  await b.run("action('end')");
  assert.equal(b.run('state.phase'), 'FINISHED');
  assert.equal(b.elements['winner-dialog'].open, false);
  assert.equal(b.elements['new-game'].textContent, 'Jogar novamente');
  const commands = b.calls.filter(call => call.path === '/api/actions');
  assert.equal(commands.length, 2);
  assert.equal(commands[0].options.body.toString(), commands[1].options.body.toString());
  assert.equal(b.run('pending'), false);
});

test('queda de conexão bloqueia ações e recupera a partida sem perder sessão', async () => {
  let offline = false;
  const b = await browser({ initial: playing(), fetch: async () => {
    if (offline) throw new TypeError('Failed to fetch');
    return response(playing());
  } });
  offline = true;
  b.streams[0].fail();
  assert.equal(b.elements['connection-alert'].hidden, false);
  assert.equal(b.elements['end-game'].disabled, true);
  assert.equal(b.elements.hand.children[0].disabled, true);
  const count = b.calls.length;
  await b.run("action('end')");
  assert.equal(b.calls.length, count);
  await b.retry();
  assert.ok(b.storage.has('uno-session'));
  offline = false;
  await b.retry();
  assert.equal(b.elements['connection-alert'].hidden, true);
  assert.equal(b.elements['end-game'].disabled, false);
  assert.equal(b.elements.hand.children[0].disabled, false);
});

test('falha ao enviar encerramento tem mensagem em português e permite reconectar', async () => {
  let offline = false;
  const b = await browser({ fetch: async () => {
    if (offline) throw new TypeError('Failed to fetch');
    return response(playing());
  } });
  offline = true;
  await b.run("action('end')");
  assert.doesNotMatch(b.elements.toast.textContent, /Failed to fetch/);
  assert.match(b.elements.toast.textContent, /Conexão interrompida/);
  assert.equal(b.run('pending'), false);
  assert.ok(b.storage.has('uno-session'));
  offline = false;
  await b.elements.reconnect.onclick();
  assert.equal(b.elements['connection-alert'].hidden, true);
});

test('recarregar sem rede preserva sessão; reinício do servidor solicita nova entrada', async () => {
  let available = false;
  const b = await browser({ fetch: async () => {
    if (!available) throw new TypeError('Failed to fetch');
    return response({ error: 'Sessão inválida ou expirada.' }, 401);
  } });
  assert.ok(b.storage.has('uno-session'));
  assert.equal(b.elements.setup.open, false);
  assert.equal(b.elements['connection-alert'].hidden, false);
  available = true;
  await b.retry();
  assert.equal(b.storage.has('uno-session'), false);
  assert.equal(b.elements.setup.open, true);
  assert.equal(b.elements['connection-alert'].hidden, true);
});

test('vitória aparece uma vez por partida e novamente após uma revanche', async () => {
  const b = await browser({ initial: playing(), reducedMotion: false });
  await b.streams[0].emit(victory());
  assert.equal(b.elements['winner-dialog'].open, true);
  assert.equal(b.elements['winner-title'].textContent, 'Você venceu!');
  assert.ok(b.animations.some(animation => animation.options.duration === 750), 'troféu animado');
  assert.ok(b.animations.filter(animation => animation.options.easing === 'ease-in').length === 48, 'confetes animados');
  b.elements['close-winner'].onclick();
  b.run('render()');
  assert.equal(b.elements['winner-dialog'].open, false);
  await b.streams[0].emit({ ...playing(), version: 4 });
  await b.streams[0].emit({ ...victory(), version: 5 });
  assert.equal(b.elements['winner-dialog'].openCount, 2);
  const reduced = await browser({ initial: victory() });
  assert.equal(reduced.elements['winner-dialog'].open, true);
  assert.equal(reduced.animations.length, 0);
});

test('quem perde recebe apenas o aviso do vencedor, inclusive ao recarregar e na revanche', async () => {
  const b = await browser({ initial: playing(), session: { ...saved, playerId: 'guest' }, reducedMotion: false });
  await b.streams[0].emit(victory());
  assert.equal(b.elements['winner-dialog'].open, false);
  assert.equal(b.elements.toast.textContent, 'Admin venceu!');
  assert.equal(b.elements.toast.classList.contains('show'), true);
  assert.equal(b.elements.turn.textContent, 'Admin venceu!');
  assert.equal(b.animations.some(animation => animation.options.duration === 750), false, 'sem troféu animado');
  assert.equal(b.animations.some(animation => animation.options.easing === 'ease-in'), false, 'sem confetes');
  const noticeTimer = [...b.timers.keys()];
  b.run('render()');
  await b.streams[0].emit(victory());
  assert.deepEqual([...b.timers.keys()], noticeTimer, 'o aviso não se repete para o mesmo resultado');
  await b.streams[0].emit({ ...playing(), version: 4 });
  await b.streams[0].emit({ ...victory(), version: 5 });
  assert.equal(b.elements['winner-dialog'].openCount, 0);
  assert.notDeepEqual([...b.timers.keys()], noticeTimer, 'a revanche gera um novo aviso');

  const reloaded = await browser({ initial: victory(), session: { ...saved, playerId: 'guest' }, reducedMotion: false });
  assert.equal(reloaded.elements['winner-dialog'].open, false);
  assert.equal(reloaded.elements.toast.textContent, 'Admin venceu!');
  assert.equal(reloaded.animations.some(animation => animation.options.duration === 750 || animation.options.easing === 'ease-in'), false);

  const owner = await browser({ initial: { ...victory(), winnerId: 'guest' }, reducedMotion: false });
  assert.equal(owner.elements['winner-dialog'].open, false, 'o administrador também recebe apenas um aviso ao perder');
  assert.equal(owner.elements.toast.textContent, 'Convidado venceu!');
  assert.equal(owner.animations.some(animation => animation.options.duration === 750 || animation.options.easing === 'ease-in'), false);
});

test('sair limpa sessão, mesa e conexão; eventos antigos não alteram uma nova sala', async () => {
  const b = await browser();
  const oldStream = b.streams[0];
  await b.elements['leave-game'].onclick();
  assert.equal(b.storage.has('uno-session'), false);
  assert.equal(oldStream.readyState, 2);
  assert.equal(b.elements.setup.open, true);
  assert.equal(b.elements.hand.children.length, 0);
  await oldStream.emit(victory());
  assert.equal(b.run('state'), null);
  assert.equal(b.elements['winner-dialog'].open, false);
});

test('pedido com tempo esgotado libera a interface e agenda reconexão', async () => {
  let hang = false;
  const b = await browser({ fetch: async (path, options) => {
    if (!hang) return response(playing());
    return new Promise((resolve, reject) => options.signal.addEventListener('abort', () => reject(options.signal.reason)));
  } });
  hang = true;
  const task = b.run('refreshConnection()');
  const timeout = [...b.timers.values()].find(timer => timer.delay === 8000);
  assert.ok(timeout);
  timeout.fn();
  await task;
  assert.equal(b.elements.reconnect.disabled, false);
  assert.equal(b.elements['connection-alert'].hidden, false);
  assert.ok([...b.timers.values()].some(timer => timer.delay === 3000));
});
