# UNO Club — front-end

Interface em HTML, CSS e JavaScript puro baseada no relatório “Jogo UNO Multijogador com RMI”, de Kayke Queiroz e Alana de Jesus.

## Abrir no VS Code

1. Abra esta pasta no VS Code (Arquivo → Abrir Pasta).
2. Abra `index.html` no navegador. Opcionalmente, use a extensão Live Server e selecione “Open with Live Server”.
3. Informe seu nome e selecione de 2 a 4 participantes.

Não precisa instalar dependências, executar compilação ou configurar um banco de dados. A interface funciona offline.

## Arquivos

- `index.html`: estrutura da mesa e janelas.
- `style.css`: layout responsivo, cartas e estados visuais.
- `app.js`: interação e simulação local com adversários automáticos.
- `animations.js`: movimento das cartas entre monte, mãos e descarte. O jogo respeita a preferência do sistema por movimento reduzido.

## Escopo

Somente front-end. Os adversários são simulados no navegador; não há multijogador em rede, autenticação ou servidor Java. A partida reinicia ao recarregar a página.

Baralho de 108 cartas, sete cartas por participante, compra, descarte, inversão, bloqueio, +2, curingas, +4, declaração UNO, penalidade e vitória. Sem acúmulo de compras, pontuação por rodadas e desafio do +4. O +4 exige ausência de cartas da cor atual. A carta inicial é sempre numérica. Após comprar, apenas a carta comprada pode ser jogada; também é possível passar. O monte é recomposto com os descartes, preservando a carta do topo.

## Integração futura

O navegador não consome Java RMI diretamente. A integração requer uma ponte Java com HTTP/WebSocket que invoque os métodos RMI e encaminhe callbacks aos navegadores. O servidor deve validar as jogadas e manter o estado oficial; a simulação local deverá ser substituída por esse adaptador. Nenhuma integração está implementada neste front-end.
