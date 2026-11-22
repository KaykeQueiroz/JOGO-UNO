# API da ponte

As respostas são JSON em UTF-8. Os pedidos POST usam Content-Type application/x-www-form-urlencoded. As ações autenticadas usam Authorization com o valor Bearer seguido do token da sessão.

| Método e caminho | Entrada | Resultado |
| --- | --- | --- |
| POST /api/rooms | name, capacity de 2 a 4 | Sessão com token, room e playerId |
| POST /api/join | name, room | Sessão |
| GET /api/state | Token no cabeçalho | Estado individual |
| POST /api/actions | Token no cabeçalho, requestId, version, action | Estado individual atualizado |
| GET /api/events | token na query | Estado inicial e atualizações SSE |
| GET /api/health | Nenhuma | status ok |

## Ações

| action | Campos adicionais | Comportamento |
| --- | --- | --- |
| start | Nenhum | Criador inicia ou reinicia uma partida com pelo menos dois jogadores |
| play | cardId, color para curinga | Descarta uma carta válida |
| draw | Nenhum | Compra uma carta |
| pass | Nenhum | Passa após comprar |
| uno | Nenhum | Declara UNO com duas cartas na mão |

As cores são red, yellow, green e blue. O baralho também usa wild para os curingas. Os valores especiais são skip, reverse, +2, wild e +4.

O estado possui room, phase, version, ownerId, players, hand, top, color, turnId, direction, deckCount, winnerId, drawnCardId, uno, playableIds, canDraw, canPass e history. phase pode ser WAITING, PLAYING ou FINISHED. players contém identificador, nome e contagem de cartas. hand contém exclusivamente as cartas do dono da sessão.

## Falhas

Erros de regra ou parâmetros retornam HTTP 400 com error em JSON. A interface deve recuperar o estado quando uma versão antiga é recusada. Pedidos acima de 8 KiB retornam 413. Falhas de comunicação RMI retornam 503.

SSE usa o token na URL porque EventSource não fornece cabeçalhos de autorização personalizados. A ponte não registra as URLs dos pedidos. Trate o token como uma credencial da partida e compartilhe apenas o código da sala.
