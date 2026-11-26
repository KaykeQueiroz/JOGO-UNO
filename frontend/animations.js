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

