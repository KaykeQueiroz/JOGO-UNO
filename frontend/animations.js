// animações das cartas: voo entre monte, mão e descarte, e criação da carta virada; respeita a preferência por menos movimento.
'use strict';

const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');

function flight(card, origin, destination, delay = 0, duration = 370) {
  if (reducedMotion.matches || !origin || !destination) return Promise.resolve();
  const start = origin.getBoundingClientRect();
  const end = destination.getBoundingClientRect();
  if (!start.width || !end.width) return Promise.resolve();

  const dx = end.left + end.width / 2 - start.left - start.width / 2;
  const dy = end.top + end.height / 2 - start.top - start.height / 2;
  const scale = end.width / start.width;
  card.classList.add('flight');
  Object.assign(card.style, {
    left: start.left + 'px', top: start.top + 'px', width: start.width + 'px',
    height: start.height + 'px'
  });
  document.body.append(card);
  const animation = card.animate([
    { transform: 'translate(0, 0) rotate(-10deg)', opacity: 1 },
    { transform: `translate(${dx * .5}px, ${dy * .5 - 34}px) rotate(15deg) scale(${(1 + scale) / 2})`, offset: .5, opacity: 1 },
    { transform: `translate(${dx}px, ${dy}px) rotate(3deg) scale(${scale})`, opacity: 1 }
  ], { delay, duration, easing: 'cubic-bezier(.22,.61,.36,1)', fill: 'both' });
  // Delayed cards should not appear on top of the deck before their flight.
  card.style.visibility = delay ? 'hidden' : 'visible';
  const reveal = setTimeout(() => { card.style.visibility = 'visible'; }, delay);
  return animation.finished.catch(() => {}).finally(() => {
    clearTimeout(reveal);
    card.remove();
  });
}

function backCard() {
  const card = document.createElement('div');
  card.className = 'card back';
  card.setAttribute('aria-hidden', 'true');
  const label = document.createElement('span');
  label.textContent = 'UNO';
  card.append(label);
  return card;
}

// A celebração fica na camada do diálogo, acima da mesa e das cartas em voo.
function celebrateWinner() {
  const dialog = document.getElementById('winner-dialog');
  const confetti = document.getElementById('confetti');
  confetti.replaceChildren();
  if (reducedMotion.matches) return;

  dialog.querySelector('.trophy').animate([
    { transform: 'scale(.3) rotate(-18deg)', opacity: 0 },
    { transform: 'scale(1.15) rotate(8deg)', opacity: 1, offset: .7 },
    { transform: 'scale(1) rotate(0)', opacity: 1 }
  ], { duration: 750, easing: 'ease-out' });

  const colors = ['#ffc84a', '#df1c2e', '#50db9c', '#74d5ee'];
  for (let index = 0; index < 48; index++) {
    const piece = document.createElement('span');
    piece.className = 'confetti-piece';
    piece.style.left = Math.random() * 100 + '%';
    piece.style.background = colors[index % colors.length];
    confetti.append(piece);
    const animation = piece.animate([
      { transform: 'translateY(0) rotate(0)', opacity: 1 },
      { transform: `translate(${Math.random() * 100 - 50}px, ${dialog.clientHeight + 40}px) rotate(${360 + Math.random() * 360}deg)`, opacity: 0 }
    ], { duration: 1800 + Math.random() * 1200, delay: Math.random() * 900, easing: 'ease-in', fill: 'both' });
    animation.finished.catch(() => {}).finally(() => piece.remove());
  }
}

function stopCelebration() {
  const dialog = document.getElementById('winner-dialog');
  dialog.getAnimations({ subtree: true }).forEach(animation => animation.cancel());
  document.getElementById('confetti').replaceChildren();
}

