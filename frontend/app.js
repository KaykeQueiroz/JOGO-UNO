// lógica da interface: conversa com a api da ponte http (fetch e eventsource), guarda a sessão da aba,
// desenha a mesa, a mão e os adversários a cada estado recebido e dispara as animações.
'use strict';

const element = id => document.getElementById(id);
const palette = { red: '#df1c2e', yellow: '#e9a70a', green: '#17874d', blue: '#175dcc', wild: '#18131e' };
const colorNames = { red: 'Vermelho', yellow: 'Amarelo', green: 'Verde', blue: 'Azul' };
const symbols = { skip: '⊘', reverse: '⇄', wild: '★' };
let session = null;
let state = null;
let events = null;
let pending = false;
let animating = false;
let queued = null;
let processing = false;
let toastTimer;
let announcedWinner = null;

function node(tag, content = '', className = '') {
  const result = document.createElement(tag);
  result.textContent = content;
  result.className = className;
  return result;
}

function notice(message) {
  element('toast').textContent = message;
  element('toast').classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => element('toast').classList.remove('show'), 4500);
}

async function request(path, form, token = session?.token) {
  const options = { headers: {} };
  if (token) options.headers.Authorization = 'Bearer ' + token;
  if (form) {
    options.method = 'POST';
    options.headers['Content-Type'] = 'application/x-www-form-urlencoded';
    options.body = new URLSearchParams(form);
  }
  const response = await fetch(path, options);
  const data = await response.json();
  if (!response.ok) throw new Error(data.error || 'Não foi possível concluir a ação.');
  return data;
}

function myTurn() {
  return state?.phase === 'PLAYING' && state.turnId === session.playerId;
}

function cardNode(card) {
  const result = node('button', '', 'card');
  result.type = 'button';
  result.style.setProperty('--card-color', palette[card.color]);
  const symbol = symbols[card.value] || card.value;
  result.append(node('span', symbol, 'corner'), node('span', symbol, 'value'),
    node('span', symbol, 'corner bottom'));
  result.setAttribute('aria-label', (colorNames[card.color] || 'Curinga') + ' ' + symbol);
  result.dataset.cardId = card.id;
  return result;
}

function render() {
  if (!state) return;
  const blocked = pending || animating;
  const mine = state.players.find(player => player.id === session.playerId);
  const myIndex = state.players.findIndex(player => player.id === session.playerId);
  const opponents = [...state.players.slice(myIndex + 1), ...state.players.slice(0, myIndex)];
  element('opponents').replaceChildren(...opponents.map((player, index) => {
    const seat = node('div', '', 'opponent' + (state.turnId === player.id ? ' active' : ''));
    seat.dataset.playerId = player.id;
    seat.append(node('span', ['👾', '🤖', '🐲'][index], 'avatar'),
      node('div', player.name), node('small', player.count + ' cartas'));
    const cards = node('div', '', 'mini-hand');
    for (let number = 0; number < Math.min(player.count, 7); number++) {
      const back = node('span', 'UNO', 'mini');
      back.style.setProperty('--tilt', (number - 3) * 3);
      cards.append(back);
    }
    seat.append(cards);
    return seat;
  }));

  element('player-name').textContent = mine.name;
  element('hand-count').textContent = state.hand.length + ' cartas';
  document.querySelector('.player .avatar').textContent = mine.name[0].toUpperCase();
  document.querySelector('.player').classList.toggle('active', myTurn());
  element('hand').replaceChildren(...state.hand.map((card, index) => {
    const result = cardNode(card);
    const offset = (index - (state.hand.length - 1) / 2) * Math.min(3, 22 / state.hand.length);
    result.style.setProperty('--fan-angle', offset + 'deg');
    result.style.setProperty('--fan-y', Math.abs(offset) * .75 + 'px');
    result.disabled = blocked || !state.playableIds.includes(card.id);
    result.classList.toggle('playable', !result.disabled);
    result.onclick = () => choose(card);
    return result;
  }));
  element('discard').replaceChildren();
  if (state.top) {
    const top = cardNode(state.top);
    top.disabled = true;
    element('discard').append(top);
  }
  element('deck-count').textContent = state.deckCount;
  element('current-color').textContent = state.top ? '● ' + colorNames[state.color] : '';
  element('direction').textContent = state.direction === 1 ? '↻ Sentido horário' : '↺ Sentido anti-horário';
  const current = state.players.find(player => player.id === state.turnId);
  const winner = state.players.find(player => player.id === state.winnerId);
  let status = myTurn() ? 'Sua vez!' : (current?.name || '') + ' está jogando';
  if (state.phase === 'WAITING') status = 'Aguardando jogadores · ' + state.players.length + ' na sala';
  if (state.phase === 'FINISHED') status = winner ? winner.name + ' venceu!' : 'Partida encerrada.';
  element('turn').textContent = status;
  element('draw').disabled = blocked || !state.canDraw;
  element('pass').disabled = blocked || !state.canPass;
  element('uno').disabled = blocked || !myTurn() || state.hand.length !== 2 || state.uno;
  element('uno').classList.toggle('armed', state.uno);
  element('uno').textContent = state.uno ? 'UNO ✓' : 'UNO!';
  const startable = session.playerId === state.ownerId && state.phase !== 'PLAYING';
  element('new-game').hidden = state.phase === 'PLAYING';
  element('new-game').textContent = state.phase === 'FINISHED' ? 'Jogar novamente' : 'Iniciar partida';
  element('new-game').disabled = blocked || !startable || state.players.length < 2;
  element('game-menu').hidden = false;
  element('leave-game').disabled = blocked;
  element('end-game').hidden = session.playerId !== state.ownerId || state.phase !== 'PLAYING';
  element('end-game').disabled = blocked;
  element('log').replaceChildren(...state.history.map(message => node('li', message)));
  element('hint').textContent = state.phase === 'WAITING'
    ? 'Compartilhe o código ' + state.room + '. O criador da sala inicia a partida.'
    : state.phase === 'FINISHED' ? 'O administrador pode iniciar uma nova partida. Use o menu para sair.'
    : state.drawnCardId ? 'Jogue a carta comprada ou passe a vez.'
    : 'Combine a cor ou o símbolo. Declare UNO antes da penúltima carta.';
  if (!myTurn()) element('colors').close();
  if (!animating) showWinner();
}

function showWinner() {
  const winner = state.players.find(player => player.id === state.winnerId);
  if (state.phase !== 'FINISHED' || !winner) {
    announcedWinner = null;
    element('winner-dialog').close();
    return;
  }
  const key = state.room + ':' + winner.id;
  if (announcedWinner === key) return;
  announcedWinner = key;
  element('menu-dialog').close();
  element('rules-dialog').close();
  element('winner-title').textContent = winner.id === session.playerId ? 'Você venceu!' : winner.name + ' venceu!';
  element('winner-message').textContent = 'Parabéns, ' + winner.name + '! A última carta foi jogada e a vitória é sua.';
  element('winner-dialog').showModal();
  celebrateWinner();
}

function playerHand(playerId) {
  if (playerId === session.playerId) return element('hand');
  return [...element('opponents').children]
    .find(seat => seat.dataset.playerId === playerId)?.querySelector('.mini-hand');
}

async function animateChange(previous, next) {
  const activeSession = session;
  const started = next.phase === 'PLAYING' && previous?.phase !== 'PLAYING';
  const played = previous?.top && next.top && previous.top.id !== next.top.id;
  if (played && !started) {
    const originHand = playerHand(previous.turnId);
    const origin = previous.turnId === session.playerId
      ? [...element('hand').children].find(card => card.dataset.cardId === next.top.id)
      : originHand?.lastElementChild;
    origin?.classList.add('arriving');
    await flight(cardNode(next.top), origin, element('discard'));
  }
  if (session !== activeSession) return;
  state = next;
  render();
  const flights = [];
  for (const player of next.players) {
    const oldCount = previous?.players.find(old => old.id === player.id)?.count || 0;
    const count = started ? Math.min(player.count, 7) : Math.min(Math.max(0, player.count - oldCount), 7);
    const hand = playerHand(player.id);
    if (!hand) continue;
    for (let index = 0; index < count; index++) {
      const target = hand.children[Math.max(0, hand.children.length - count + index)];
      if (!target) continue;
      target.classList.add('arriving');
      flights.push(flight(backCard(), element('draw'), target, index * 55)
        .finally(() => target.classList.remove('arriving')));
    }
  }
  await Promise.all(flights);
}

async function receive(next) {
  if (!session || next.room !== session.room || (state && next.version <= state.version)) return;
  if (!queued || next.version > queued.version) queued = next;
  if (processing) return;
  processing = true;
  try {
    while (queued) {
      const update = queued;
      const activeSession = session;
      queued = null;
      if (state && update.version <= state.version) continue;
      animating = true;
      render();
      try {
        await animateChange(state, update);
      } catch (error) {
        console.error('Falha na animação', error);
        if (session === activeSession) state = update;
      } finally {
        animating = false;
        render();
      }
    }
  } finally {
    processing = false;
  }
}

async function action(name, extra = {}) {
  if (!state || pending || animating) return;
  pending = true;
  render();
  const requestId = Array.from(crypto.getRandomValues(new Uint8Array(16)),
    value => value.toString(16).padStart(2, '0')).join('');
  const command = { action: name, version: state.version, requestId, ...extra };
  try {
    // Reutiliza o identificador se a resposta se perder após uma jogada aceita.
    let result;
    try {
      result = await request('/api/actions', command);
    } catch (error) {
      if (!(error instanceof TypeError)) throw error;
      result = await request('/api/actions', command);
    }
    await receive(result);
  } catch (error) {
    notice(error.message);
    try { await receive(await request('/api/state')); } catch (refreshError) { console.error(refreshError); }
  } finally {
    pending = false;
    render();
  }
}

function choose(card) {
  if (pending || animating || !state.playableIds.includes(card.id)) return;
  if (card.color !== 'wild') {
    action('play', { cardId: card.id });
    return;
  }
  element('colors').querySelector('.color-options').replaceChildren(
    ...Object.entries(colorNames).map(([color, label]) => {
      const button = node('button', label);
      button.style.background = palette[color];
      button.onclick = () => {
        element('colors').close();
        action('play', { cardId: card.id, color });
      };
      return button;
    }));
  element('colors').showModal();
}

async function connect(saved) {
  session = saved;
  state = null;
  sessionStorage.setItem('uno-session', JSON.stringify(saved));
  events?.close();
  await receive(await request('/api/state'));
  document.querySelector('.mode').textContent = 'Sala ' + session.room;
  events = new EventSource('/api/events?token=' + encodeURIComponent(session.token));
  events.onmessage = event => { if (session === saved) receive(JSON.parse(event.data)); };
  events.onopen = () => {
    if (session === saved) document.querySelector('.mode').textContent = 'Sala ' + saved.room + ' · conectado';
  };
  events.onerror = () => {
    if (session === saved) document.querySelector('.mode').textContent = 'Reconectando à sala ' + saved.room;
  };
  element('setup').close();
}

function resetSession() {
  events?.close();
  events = null;
  sessionStorage.removeItem('uno-session');
  session = null;
  state = null;
  queued = null;
  announcedWinner = null;
  for (const id of ['menu-dialog', 'rules-dialog', 'winner-dialog', 'colors']) element(id).close();
  for (const id of ['hand', 'opponents', 'discard', 'log']) element(id).replaceChildren();
  for (const id of ['player-name', 'hand-count', 'deck-count', 'current-color', 'direction', 'hint']) element(id).textContent = '';
  document.querySelector('.player .avatar').textContent = '?';
  document.querySelector('.player').classList.remove('active');
  document.querySelector('.mode').textContent = 'Multijogador';
  element('turn').textContent = 'Crie ou entre em uma sala';
  for (const id of ['draw', 'pass', 'uno']) element(id).disabled = true;
  element('uno').classList.remove('armed');
  element('uno').textContent = 'UNO!';
  element('new-game').hidden = true;
  element('game-menu').hidden = true;
  element('room-code').value = '';
}

async function leaveGame() {
  if (!session || pending || animating) return;
  pending = true;
  render();
  try {
    try {
      await request('/api/leave', {});
    } catch (error) {
      if (!(error instanceof TypeError)) throw error;
      await request('/api/leave', {});
    }
    resetSession();
    element('setup').showModal();
    notice('Você saiu da partida.');
  } catch (error) {
    notice(error.message);
  } finally {
    pending = false;
    render();
  }
}

element('draw').onclick = () => action('draw');
element('pass').onclick = () => action('pass');
element('uno').onclick = () => action('uno');
element('new-game').onclick = () => action('start');
element('game-menu').onclick = () => element('menu-dialog').showModal();
element('close-menu').onclick = () => element('menu-dialog').close();
element('leave-game').onclick = leaveGame;
element('end-game').onclick = () => {
  element('menu-dialog').close();
  action('end');
};
element('rules').onclick = () => {
  element('menu-dialog').close();
  element('rules-dialog').showModal();
};
element('close-rules').onclick = () => element('rules-dialog').close();
element('close-winner').onclick = () => element('winner-dialog').close();
element('winner-dialog').addEventListener('close', stopCelebration);
element('setup').addEventListener('cancel', event => { if (!state) event.preventDefault(); });
element('setup-form').onsubmit = async event => {
  event.preventDefault();
  const submit = element('setup-form').querySelector('.primary');
  submit.disabled = true;
  try {
    const name = element('name').value.trim();
    const code = element('room-code').value.trim();
    const saved = code ? await request('/api/join', { name, room: code }, null)
      : await request('/api/rooms', { name, capacity: element('players').value }, null);
    await connect(saved);
  } catch (error) {
    notice(error.message);
  } finally {
    submit.disabled = false;
  }
};

(async function restore() {
  const saved = sessionStorage.getItem('uno-session');
  if (saved) {
    try {
      await connect(JSON.parse(saved));
      return;
    } catch (error) {
      resetSession();
      notice(error.message);
    }
  }
  element('setup').showModal();
})();
