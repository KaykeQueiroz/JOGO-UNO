# UNO Multijogador

Jogo acadêmico com servidor Java RMI e interface em HTML, CSS e JavaScript. As regras e o estado oficial da partida ficam no servidor. A ponte HTTP entrega as ações do navegador ao objeto remoto e encaminha seus callbacks para as abas usando Server-Sent Events (SSE).

## Requisitos

- JDK 21 ou superior com java e javac no PATH.
- Navegador com suporte a EventSource e Web Animations API.
- Node.js 18 ou superior apenas para executar os testes da interface.
- VS Code pode ser usado para abrir e editar a pasta inteira.

O projeto usa somente a biblioteca padrão do Java.

## Executar no Windows

Na raiz do projeto, execute no terminal:

```powershell
.\start.cmd
```

Abra http://localhost:8080. Crie uma sala e copie o código exibido no topo. Em outra aba, entre com outro nome e o mesmo código. Quem criou a sala pode iniciar quando houver pelo menos dois participantes. A sala aceita até o limite escolhido, entre dois e quatro.

Cada aba guarda a própria sessão em sessionStorage. Recarregar uma aba recupera a mão e a participação. Abra uma nova aba manualmente para entrar como outro jogador, pois duplicar a aba pode copiar sua sessão.

A opção Jogar novamente aparece ao fim da partida para o criador da sala.

Durante a partida, o ícone de menu no topo reúne as instruções e a opção de sair. O administrador também pode encerrar a partida, sem declarar um vencedor. Ao sair, a administração passa ao primeiro participante restante. Com pelo menos dois jogadores a partida continua; se restar apenas um, a sala volta a aguardar participantes. Salas vazias são removidas. Uma vitória por descarte da última carta exibe o vencedor com troféu e confetes, respeitando a preferência por menos movimento.

O servidor deve continuar aberto enquanto houver jogadores na mesa. Encerrar uma partida pelo menu mantém o servidor e a sala disponíveis para uma revanche. Se a conexão cair, a interface bloqueia as ações e tenta recuperar a sessão automaticamente; o botão Reconectar agora permite tentar imediatamente. Reiniciar o servidor apaga as salas em memória, e os jogadores precisam entrar novamente.

Execute `test.cmd` no Windows ou `sh test.sh` no Linux/macOS para verificar as regras, a comunicação RMI/HTTP/SSE e a interface. Os testes da interface também podem ser executados separadamente com `node --test frontend/tests/interface.test.cjs`.

## Executar no Linux ou macOS

```sh
sh start.sh
```

## Jogar em computadores diferentes

No computador que executa o projeto, use.

```powershell
.\start.cmd -Duno.httpHost=0.0.0.0
```

Os participantes acessam http://IP-DO-COMPUTADOR:8080 na mesma rede. Autorize a porta HTTP 8080 no firewall da rede privada quando necessário. O RMI fica entre a ponte e o servidor no computador que executa o projeto. Os navegadores usam a porta HTTP.

Para trocar as portas.

```powershell
.\start.cmd -Duno.httpPort=8081 -Duno.registryPort=1098 -Duno.gamePort=1102
```

## Organização

```text
frontend/
  index.html
  style.css
  app.js
  animations.js
backend/
  src/main/java/uno/
    DadosJogo.java
    ServicoUno.java
    OuvinteJogo.java
    ErroJogo.java
    Sala.java
    ServidorUno.java
    ServidorHttp.java
    ConversorJson.java
    Aplicacao.java
  src/test/java/uno/
    TesteJogo.java
    TesteRede.java
```

- DadosJogo contém cartas, sessão, comandos e a visão individual da partida.
- ServicoUno define os métodos remotos.
- OuvinteJogo recebe as atualizações do servidor.
- Sala aplica as regras de uma sala.
- ServidorUno controla salas, sessões, concorrência e notificações.
- ServidorHttp serve o front-end e traduz HTTP e SSE para RMI.
- ConversorJson escreve os DTOs em JSON. Os pedidos usam formulário URL-encoded.
- Aplicacao inicia o Registry, registra JogoUno e conecta a ponte usando um stub remoto.

As ações da interface dependem das permissões enviadas pelo servidor. Abra a interface pelo endereço do servidor; abrir o HTML diretamente ou usar Live Server não conecta à API.

## Comunicação

1. O navegador envia a ação por HTTP.
2. A ponte invoca execute no stub de ServicoUno.
3. ServidorUno valida a sessão e a versão da partida.
4. Sala verifica turno, posse da carta e regras.
5. O servidor atualiza a versão e agenda os callbacks.
6. Cada callback contém somente a mão do destinatário e informações públicas.
7. A ponte encaminha o estado por SSE e a interface anima a alteração.

Os callbacks são entregues fora do monitor que protege as regras. Um cliente desconectado pode recuperar seu estado pela mesma sessão. O EventSource tenta restabelecer a conexão automaticamente.

## Regras adotadas

- Baralho com 108 cartas e sete cartas por participante.
- A primeira carta da mesa é numérica.
- Jogada exige a mesma cor, número ou ação, ou um curinga permitido.
- Compra de uma carta quando o jogador não possui carta válida.
- Após comprar, somente a carta comprada pode ser jogada. O jogador também pode passar.
- Bloqueio pula o próximo participante.
- Inversão troca o sentido. Com dois jogadores, devolve a vez a quem jogou.
- +2 e +4 aplicam a compra e pulam o próximo jogador.
- +4 exige ausência de outra carta da cor atual.
- Curingas exigem uma das quatro cores válidas.
- UNO pode ser declarado antes de descartar a penúltima carta. A declaração é opcional, sem compra automática de cartas por esquecer.
- O jogador que esvazia a mão vence. A compra de uma carta especial final é aplicada antes de encerrar.
- Não há acúmulo de +2/+4, desafio do +4 ou pontuação por rodadas.

## Concorrência e repetição

As chamadas que acessam o estado são sincronizadas em ServidorUno. Cada comando informa a versão recebida e um requestId. Se duas ações concorrentes chegam com a mesma versão, apenas a primeira válida é aceita. Repetições do mesmo requestId, guardado entre os 256 pedidos mais recentes da sessão, retornam o estado sem repetir a ação.

O histórico contém no máximo doze mensagens. O servidor aceita até cem salas e elimina salas após duas horas sem chamadas de consulta ou alteração. As partidas e sessões ficam em memória e são perdidas ao reiniciar o processo.

## Testes

No Windows.

```powershell
.\test.cmd
```

No Linux ou macOS.

```sh
sh test.sh
```

TesteJogo verifica distribuição, posse de cartas, turno, cartas especiais, compra, UNO, reciclagem, vitória, versões, repetição de comandos, concorrência, callbacks e privacidade. Também executa noventa partidas simuladas e verifica a conservação das 108 cartas.

Para executar somente o teste de rede após compilar:

```powershell
java -cp backend/build/classes uno.TesteRede
```

Os scripts de teste executam TesteJogo e TesteRede. TesteRede verifica chamadas RMI, callbacks remotos, entrega da interface por HTTP, execução de uma ação e recebimento pelo SSE. Os testes de rede exigem conexões locais permitidas.

## Processos separados

O modo padrão inicia servidor e ponte no mesmo processo, usando a comunicação RMI entre os objetos remotos. Para executar em dois terminais no mesmo computador, primeiro compile com build.ps1 ou build.sh.

Terminal do servidor.

```powershell
java "-Duno.mode=server" -cp backend/build/classes uno.Aplicacao
```

Terminal da ponte.

```powershell
java "-Duno.mode=bridge" -cp backend/build/classes uno.Aplicacao
```

Execute os comandos na raiz. A opção uno.frontend permite informar outro caminho para os arquivos do front-end.

## Sessões e limitações

As salas usam sessões temporárias, reconhecidas por tokens gerados no servidor. O código da sala permite entrada enquanto há vagas e a partida ainda está aguardando. Quem perdeu a conexão mantém sua posição e deve retornar à mesma aba. A partida aguarda o participante no seu turno.

O projeto não possui contas, banco de dados, expulsão de participantes, desistência ou recuperação após reinício. HTTP e RMI estão configurados para uma rede privada. Para hospedagem pública, o transporte precisa de HTTPS e de controles adequados de acesso e conexão.
