'use strict';
// Adaptador local de demonstração. O navegador não acessa Java RMI diretamente.
// Uma futura ponte HTTP/WebSocket deverá fornecer o estado validado pelo servidor.
const $ = id => document.getElementById(id);
const palette = {red:'#df1c2e',yellow:'#e9a70a',green:'#17874d',blue:'#175dcc',wild:'#18131e'};
const colorNames = {red:'Vermelho',yellow:'Amarelo',green:'Verde',blue:'Azul'};
let state, timer, generation=0, toastTimer;
let animating = false;
const text = (tag, value, cls='') => {const el=document.createElement(tag);el.textContent=value;el.className=cls;return el;};
function notice(message){$('toast').textContent=message;$('toast').classList.add('show');clearTimeout(toastTimer);toastTimer=setTimeout(()=>$('toast').classList.remove('show'),3000);}
function log(message){state.logs.unshift(message);state.logs=state.logs.slice(0,5);}
function buildDeck(){let deck=[];for(const color of Object.keys(colorNames)){deck.push({color,value:'0'});for(const value of ['1','2','3','4','5','6','7','8','9','⊘','⇄','+2'])for(let i=0;i<2;i++)deck.push({color,value});}for(let i=0;i<4;i++)deck.push({color:'wild',value:'★'},{color:'wild',value:'+4'});return shuffle(deck);}
function shuffle(deck){for(let i=deck.length-1;i>0;i--){const j=Math.floor(Math.random()*(i+1));[deck[i],deck[j]]=[deck[j],deck[i]];}return deck;}
function take(player, count=1){for(let i=0;i<count;i++){if(!state.deck.length&&state.discards.length>1){const top=state.discards.pop();state.deck=shuffle(state.discards);state.discards=[top];}if(state.deck.length)player.hand.push(state.deck.pop());}}
function start(name,count){clearTimeout(timer);generation++;$('colors').close();state={players:Array.from({length:count},(_,i)=>({name:i?['Alana','Lucas','Marina'][i-1]:name,hand:[]})),deck:buildDeck(),discards:[],current:0,direction:1,color:'red',drawn:null,uno:false,over:false,choosing:false,logs:[]};state.players.forEach(p=>take(p,7));let index=state.deck.findIndex(c=>/^\d$/.test(c.value));const first=state.deck.splice(index,1)[0];state.discards.push(first);state.color=first.color;log('Partida iniciada. Você começa!');render();}
function allowed(card,player=state.current){const top=state.discards.at(-1);if(card.value==='+4')return !state.players[player].hand.some(c=>c.color===state.color);return card.color==='wild'||card.color===state.color||card.value===top.value;}
function cardNode(card,button=false){const el=document.createElement(button?'button':'div');el.className='card';el.style.setProperty('--card-color',palette[card.color]);el.append(text('span',card.value,'corner'),text('span',card.value,'value'),text('span',card.value,'corner bottom'));if(button)el.setAttribute('aria-label',`${card.color==='wild'?'Curinga':colorNames[card.color]} ${card.value}`);return el;}
function render(){const mine=state.players[0];$('new-game').disabled=animating;$('table').querySelector('.player').classList.toggle('active',state.current===0&&!state.over);$('table').querySelector('.player .avatar').textContent=mine.name[0].toUpperCase();$('player-name').textContent=mine.name;$('hand-count').textContent=`${mine.hand.length} cartas na mão`;$('direction').textContent=state.direction===1?'↻ Sentido horário':'↺ Sentido anti-horário';$('current-color').textContent='● '+colorNames[state.color];$('deck-count').textContent=state.deck.length;$('discard').replaceChildren(cardNode(state.discards.at(-1)));$('turn').textContent=state.over?`${state.players[state.current].name} venceu a partida!`:state.current===0?'Sua vez. Qual vai ser a jogada?':`${state.players[state.current].name} está pensando…`;
 $('opponents').replaceChildren(...state.players.slice(1).map((p,i)=>{const node=text('div','','opponent'+(state.current===i+1?' active':''));node.append(text('span',['👾','🤖','🐲'][i],'avatar'),text('div',p.name),text('small',`${p.hand.length} cartas`));const mini=text('div','','mini-hand');for(let k=0;k<Math.min(p.hand.length,7);k++){const card=text('span','UNO','mini');card.style.setProperty('--tilt',(k-3)*3);mini.append(card);}node.append(mini);return node;}));
 $('hand').replaceChildren(...mine.hand.map(card=>{const el=cardNode(card,true);const offset = (mine.hand.indexOf(card) - (mine.hand.length - 1) / 2) * Math.min(3, 22 / mine.hand.length);el.style.setProperty('--fan-angle', offset + 'deg');el.style.setProperty('--fan-y', Math.abs(offset) * .75 + 'px');el.disabled=animating||state.over||state.current!==0||state.choosing||!allowed(card,0)||(state.drawn!==null&&state.drawn!==card);if(!el.disabled)el.classList.add('playable');el.onclick=()=>selectCard(card);return el;}));
 $('draw').disabled=animating||state.over||state.current!==0||state.drawn!==null||state.choosing||mine.hand.some(c=>allowed(c,0));$('pass').disabled=animating||state.over||state.current!==0||state.drawn===null||state.choosing;$('uno').disabled=animating||state.over||state.current!==0||mine.hand.length!==2||state.choosing;$('uno').classList.toggle('armed',state.uno);$('uno').textContent=state.uno?'UNO ✓':'UNO!';$('log').replaceChildren(...state.logs.map(m=>text('li',m)));$('hint').textContent=state.drawn?'Jogue a carta comprada ou passe a vez.':'Combine a cor ou o símbolo da carta na mesa.';
}
function nextIndex(steps=1){return (state.current+steps*state.direction+state.players.length*steps)%state.players.length;}
function selectCard(card){if(animating||state.over||state.current!==0||state.choosing||!allowed(card,0)||(state.drawn!==null&&state.drawn!==card))return;if(card.color==='wild'){state.choosing=true;render();$('colors').showModal();$('colors').querySelector('.color-options').replaceChildren(...Object.keys(colorNames).map(color=>{const b=text('button',colorNames[color]);b.style.background=palette[color];b.onclick=()=>{$('colors').close();state.choosing=false;play(card,color);};return b;}));}else play(card,card.color);}
function commitPlay(card,color){const player=state.players[state.current];const index=player.hand.indexOf(card);if(index<0||!allowed(card))return;player.hand.splice(index,1);state.discards.push(card);state.color=color;log(`${player.name} jogou ${card.value} · ${colorNames[color]}.`);if(player.hand.length===1){if(state.current===0&&!state.uno){take(player,2);log('UNO não declarado: você comprou 2 cartas.');notice('Lembre de declarar UNO antes da penúltima carta!');}else log(`${player.name}: UNO!`);}if(!player.hand.length){state.over=true;notice(`${player.name} venceu! Inicie uma nova partida para jogar novamente.`);render();return;}let steps=1;if(card.value==='⇄'){state.direction*=-1;if(state.players.length===2)steps=2;}if(card.value==='⊘')steps=2;if(card.value==='+2'||card.value==='+4'){const target=state.players[nextIndex()];take(target,card.value==='+2'?2:4);log(`${target.name} comprou ${card.value.slice(1)} cartas e perdeu a vez.`);steps=2;}state.current=nextIndex(steps);state.drawn=null;state.uno=false;render();schedule();}
function advance(){state.current=nextIndex();state.drawn=null;state.uno=false;render();schedule();}
function schedule(){clearTimeout(timer);if(!state.over&&state.current!==0){const token=generation;timer=setTimeout(async()=>{if(token!==generation)return;if($('setup').open){schedule();return;}const p=state.players[state.current];let card=p.hand.find(c=>allowed(c));if(!card){const before=p.hand.length;take(p);card=p.hand.length>before?p.hand.at(-1):null;log(`${p.name} comprou uma carta.`);if(card)await animateDraw(state.current);if(token!==generation)return;if(!card||!allowed(card)){advance();return;}}const colors=Object.keys(colorNames);const color=colors.reduce((best,c)=>p.hand.filter(x=>x.color===c).length>p.hand.filter(x=>x.color===best).length?c:best,'red');play(card,card.color==='wild'?color:card.color);},1100);}}
$('draw').onclick=async()=>{if($('draw').disabled)return;const p=state.players[0],before=p.hand.length;take(p);if(p.hand.length===before){log('Monte esgotado. A vez passou.');advance();return;}state.drawn=p.hand.at(-1);log(`${p.name} comprou uma carta.`);await animateDraw(0);if(state.drawn&&!allowed(state.drawn,0))notice('A carta comprada não pode ser jogada. Passe a vez.');};
$('pass').onclick=()=>{if(!$('pass').disabled){log(`${state.players[0].name} passou a vez.`);advance();}};
$('uno').onclick=()=>{if(!$('uno').disabled){state.uno=true;notice('UNO declarado para a próxima jogada!');render();}};
$('rules').onclick=()=>$('rules-dialog').showModal();$('close-rules').onclick=()=>$('rules-dialog').close();$('new-game').onclick=()=>$('setup').showModal();
$('setup-form').onsubmit=e=>{e.preventDefault();const name=$('name').value.trim();if(!name){$('name').setCustomValidity('Digite seu nome.');$('name').reportValidity();return;}$('setup').close();start(name,Number($('players').value));animateDeal();};$('name').oninput=()=>$('name').setCustomValidity('');
$('colors').addEventListener('cancel',()=>{state.choosing=false;render();});
$('setup').addEventListener('cancel',e=>{if(!state)e.preventDefault();});

function opponentHand(playerIndex) {
  return $('opponents').children[playerIndex - 1].querySelector('.mini-hand');
}

async function play(card, color) {
  if (animating || state.over || !allowed(card)) return;
  const playerIndex = state.current;
  const cardIndex = state.players[playerIndex].hand.indexOf(card);
  if (cardIndex < 0) return;

  animating = true;
  render();
  const origin = playerIndex === 0
    ? $('hand').children[cardIndex]
    : opponentHand(playerIndex).lastElementChild;
  if (origin) origin.classList.add('arriving');
  try {
    await flight(cardNode(card), origin, $('discard'));
  } finally {
    animating = false;
    commitPlay(card, color);
  }
}

async function animateDraw(playerIndex) {
  animating = true;
  render();
  const target = playerIndex === 0
    ? $('hand').lastElementChild
    : opponentHand(playerIndex).lastElementChild;
  if (playerIndex === 0) {
    if (target.offsetLeft + target.offsetWidth > $('hand').clientWidth + $('hand').scrollLeft) {
      $('hand').scrollLeft = $('hand').scrollWidth;
    }
  }
  target?.classList.add('arriving');
  try {
    await flight(backCard(), $('draw'), target);
  } finally {
    animating = false;
    render();
  }
}

async function animateDeal() {
  animating = true;
  render();
  const hands = [$('hand'), ...state.players.slice(1).map((_, index) => opponentHand(index + 1))];
  const motions = [];
  for (let round = 0; round < 7; round++) {
    hands.forEach((hand, playerIndex) => {
      const target = hand.children[round];
      const delay = (round * hands.length + playerIndex) * 30;
      target.classList.add('arriving');
      motions.push(flight(backCard(), $('draw'), target, delay, 300)
        .finally(() => target.classList.remove('arriving')));
    });
  }
  try {
    await Promise.all(motions);
  } finally {
    animating = false;
    render();
  }
}

start('Kayke',4);
$('setup').showModal();
