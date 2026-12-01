package uno;

import java.util.*;
import static uno.DadosJogo.*;

/**
 * representa uma sala: jogadores, baralho, descarte e todas as regras do uno.
 * 
 * esta classe não controla concorrência sozinha. quem protege o acesso é o ServidorUno,
 * cujos métodos públicos são synchronized, então só uma thread mexe na sala por vez.
 * somente o servidor altera as mãos dos jogadores.
 */

final class Sala {

    // cores das cartas comuns, também são as cores aceitas ao escolher a cor de um curinga
    static final List<String> COLORS = List.of("red", "yellow", "green", "blue");

    // fases possíveis da sala
    static final String WAITING = "WAITING";    // esperando jogadores e o início da partida
    static final String PLAYING = "PLAYING";    // partida em andamento
    static final String FINISHED = "FINISHED";  // alguém ficou sem cartas e venceu

    // quantas mensagens do histórico ficam guardadas
    private static final int MAX_HISTORY = 12;

    // um participante da sala
    static final class Player {
        final String id = UUID.randomUUID().toString();     // identificador público, todos podem ver
        final String token = UUID.randomUUID().toString();  // "senha" da sessão, só o próprio jogador conhece
        final String name;
        final List<Card> hand = new ArrayList<>();          // cartas na mão (privadas)

        // ids dos pedidos já executados, serve para não repetir uma jogada se o pedido chegar duas vezes
        final LinkedHashSet<String> requests = new LinkedHashSet<>();

        boolean uno;  // true depois que o jogador declara uno

        Player(String name) {
            this.name = name;
        }
    }

    final String code;      // código da sala
    final int capacity;     // máximo de jogadores (2 a 4)
    final List<Player> players = new ArrayList<>();  // o primeiro da lista é quem criou a sala
    final List<Card> deck = new ArrayList<>();       // monte de compra (a carta do fim é a próxima a sair)
    final List<Card> discard = new ArrayList<>();    // pilha de descarte (a última carta é o topo)
    final LinkedList<String> history = new LinkedList<>();  // mensagens recentes, a mais nova primeiro

    String phase = WAITING;
    String color = "red";       // cor ativa, pode ser diferente da cor do topo depois de um curinga
    String drawnCardId;         // carta comprada nesta vez (null se o jogador ainda não comprou)
    String winnerId;            // id do vencedor
    int turn;                   // posição, na lista de jogadores, de quem joga agora
    int direction = 1;          // 1 = sentido normal, -1 = invertido
    long version;               // aumenta a cada mudança
    long touchedAt = System.currentTimeMillis();  // último uso da sala, usado para limpar salas paradas

    Sala(String code, int capacity, String name) {
        this.code = code;
        this.capacity = capacity;

        // quem cria a sala já entra como primeiro jogador
        players.add(new Player(name));
        note(name + " criou a sala.");
    }

    // monta um baralho completo de 108 cartas já embaralhado
    static List<Card> newDeck() {
        List<Card> cards = new ArrayList<>();

        // valores que aparecem duas vezes em cada cor
        List<String> valuesTwice = List.of("1", "2", "3", "4", "5", "6", "7", "8", "9",
                "skip", "reverse", "+2");

        for (String color : COLORS) {
            // o zero aparece uma única vez em cada cor
            cards.add(card(color, "0"));

            for (String value : valuesTwice) {
                cards.add(card(color, value));
                cards.add(card(color, value));
            }
        }

        // quatro curingas comuns e quatro curingas +4
        for (int i = 0; i < 4; i++) {
            cards.add(card("wild", "wild"));
            cards.add(card("wild", "+4"));
        }

        Collections.shuffle(cards);
        return cards;
    }

    // cria uma carta com um id único
    private static Card card(String color, String value) {
        return new Card(UUID.randomUUID().toString(), color, value);
    }

    // inicia (ou reinicia) a partida
    void start(Player player) throws ErroJogo {
        boolean isOwner = (player == players.get(0));
        boolean alreadyPlaying = PLAYING.equals(phase);
        boolean hasEnoughPlayers = (players.size() >= 2);

        // as três condições abaixo precisam ser verdadeiras para a partida começar
        require(isOwner, "Somente quem criou a sala pode iniciar.");
        require(!alreadyPlaying, "A partida já começou.");
        require(hasEnoughPlayers, "Aguarde pelo menos dois jogadores.");

        // prepara um baralho novo e limpa tudo da partida anterior
        deck.clear();
        deck.addAll(newDeck());
        discard.clear();
        history.clear();

        for (Player participant : players) {
            participant.hand.clear();
            participant.uno = false;
        }

        // distribui 7 cartas para cada jogador, uma de cada vez, como numa mesa de verdade
        for (int round = 0; round < 7; round++) {
            for (Player participant : players) {
                draw(participant, 1);
            }
        }

        // a primeira carta do descarte precisa ser numérica (nada de cartas especiais no início)
        int firstNumberIndex = 0;
        while (!isNumberCard(deck.get(firstNumberIndex))) {
            firstNumberIndex++;
        }
        Card firstCard = deck.remove(firstNumberIndex);
        discard.add(firstCard);

        // estado inicial da partida
        color = firstCard.color();
        turn = 0;
        direction = 1;
        winnerId = null;
        drawnCardId = null;
        phase = PLAYING;

        note("Partida iniciada. " + players.get(turn).name + " começa.");
    }

    // diz se a carta é numérica (valor de 0 a 9)
    private static boolean isNumberCard(Card card) {
        return card.value().matches("[0-9]");
    }

    // ponto de entrada das ações de um jogador: valida de quem é a vez e chama a ação certa
    void action(Player player, Command command) throws ErroJogo {
        String action = command.action();

        // iniciar a partida não depende de ser a vez de alguém
        if ("start".equals(action)) {
            start(player);
            return;
        }

        if ("end".equals(action)) {
            require(player == players.get(0), "Somente o administrador pode encerrar a partida.");
            require(PLAYING.equals(phase), "A partida não está em andamento.");
            phase = FINISHED;
            winnerId = null;
            drawnCardId = null;
            for (Player participant : players) participant.uno = false;
            note("Partida encerrada pelo administrador.");
            return;
        }

        // as demais ações só valem durante a partida e na vez do jogador
        boolean gameInProgress = PLAYING.equals(phase);
        require(gameInProgress, "A partida não está em andamento.");

        boolean isPlayersTurn = (players.get(turn) == player);
        require(isPlayersTurn, "Aguarde sua vez.");

        switch (action) {
            case "play" -> play(player, command.cardId(), command.color());
            case "draw" -> buy(player);
            case "pass" -> pass(player);
            case "uno" -> declareUno(player);
            default -> throw new ErroJogo("Ação desconhecida.");
        }
    }

    void leave(Player player) {
        int index = players.indexOf(player);
        if (index < 0) return;
        boolean ownerLeaving = index == 0;
        boolean playing = PLAYING.equals(phase);
        boolean leavingTurn = playing && index == turn;
        // Guarda o próximo turno antes de remover a posição da lista.
        Player nextPlayer = playing ? players.get(leavingTurn ? next(1) : turn) : null;
        if (playing) {
            deck.addAll(player.hand);
            Collections.shuffle(deck);
        }
        player.hand.clear();
        players.remove(index);
        note(player.name + " saiu da partida.");
        if (players.isEmpty()) return;

        if (playing && players.size() < 2) {
            phase = WAITING;
            winnerId = null;
            drawnCardId = null;
            turn = 0;
            direction = 1;
            deck.clear();
            discard.clear();
            for (Player participant : players) {
                participant.hand.clear();
                participant.uno = false;
            }
            note("Partida interrompida. Aguardando pelo menos dois jogadores.");
        } else if (playing) {
            turn = players.indexOf(nextPlayer);
            if (leavingTurn) drawnCardId = null;
        }
        if (player.id.equals(winnerId)) winnerId = null;
        if (ownerLeaving) note(players.get(0).name + " agora é o administrador da sala.");
    }

    // passa a vez, o que só é permitido depois de comprar uma carta
    private void pass(Player player) throws ErroJogo {
        boolean alreadyDrew = (drawnCardId != null);
        require(alreadyDrew, "Compre uma carta antes de passar.");

        note(player.name + " passou a vez.");
        advance(1);
    }

    // declara uno, o que só faz sentido quando o jogador tem exatamente duas cartas
    private void declareUno(Player player) throws ErroJogo {
        boolean hasTwoCards = (player.hand.size() == 2);
        boolean alreadyDeclared = player.uno;

        require(hasTwoCards, "Declare UNO antes de jogar a penúltima carta.");
        require(!alreadyDeclared, "UNO já declarado.");

        player.uno = true;
        note(player.name + " declarou UNO.");
    }

    // joga uma carta da mão no descarte e aplica o efeito dela
    void play(Player player, String cardId, String chosenColor) throws ErroJogo {
        // 1) a carta precisa estar na mão de quem está jogando
        Card card = findCardInHand(player, cardId);

        // 2) se o jogador acabou de comprar, só pode jogar justamente essa carta
        boolean justDrew = (drawnCardId != null);
        if (justDrew) {
            boolean isTheDrawnCard = drawnCardId.equals(cardId);
            require(isTheDrawnCard, "Você só pode jogar a carta que acabou de comprar.");
        }

        // 3) a carta precisa combinar com o descarte
        require(playable(player, card), "A carta não combina com o descarte.");

        // 4) curinga exige escolher uma cor válida, as demais cartas mantêm a própria cor
        String nextColor = card.color();
        boolean isWild = "wild".equals(card.color());
        if (isWild) {
            boolean validColor = COLORS.contains(chosenColor);
            require(validColor, "Escolha uma cor válida.");
            nextColor = chosenColor;
        }

        // a jogada é válida: tira a carta da mão e coloca no descarte
        player.hand.remove(card);
        discard.add(card);
        color = nextColor;
        note(player.name + " jogou " + label(card) + ".");

        // quem fica com uma carta sem ter declarado uno compra duas de penalidade
        boolean hasOneCardLeft = (player.hand.size() == 1);
        boolean forgotUno = hasOneCardLeft && !player.uno;
        if (forgotUno) {
            draw(player, 2);
            note(player.name + " esqueceu o UNO e comprou duas cartas.");
        }

        // steps indica quantas posições o turno avança (1 = próximo jogador, 2 = pula um jogador)
        int steps = 1;
        String value = card.value();

        if ("reverse".equals(value)) {
            direction = direction * -1;

            // com apenas dois jogadores, inverter o sentido funciona como bloqueio
            if (players.size() == 2) {
                steps = 2;
            }
        }

        if ("skip".equals(value)) {
            steps = 2;
        }

        boolean isDrawTwo = "+2".equals(value);
        boolean isDrawFour = "+4".equals(value);
        if (isDrawTwo || isDrawFour) {
            // o próximo jogador compra as cartas e perde a vez
            Player target = players.get(next(1));

            int quantity = 4;
            if (isDrawTwo) {
                quantity = 2;
            }

            draw(target, quantity);
            note(target.name + " comprou " + quantity + " cartas e perdeu a vez.");
            steps = 2;
        }

        // se a mão esvaziou, o jogador venceu e a partida termina sem passar a vez
        boolean emptyHand = player.hand.isEmpty();
        if (emptyHand) {
            winnerId = player.id;
            phase = FINISHED;
            drawnCardId = null;
            note(player.name + " venceu a partida!");
            return;
        }

        advance(steps);
    }

    // procura na mão do jogador a carta com o id informado
    private Card findCardInHand(Player player, String cardId) throws ErroJogo {
        for (Card card : player.hand) {
            if (card.id().equals(cardId)) {
                return card;
            }
        }
        throw new ErroJogo("Esta carta não pertence à sua mão.");
    }

    // compra uma carta, o que só é permitido quando não há nenhuma jogada válida
    void buy(Player player) throws ErroJogo {
        boolean alreadyDrew = (drawnCardId != null);
        require(!alreadyDrew, "Você já comprou nesta vez.");
        require(!hasPlayableCard(player), "Você tem uma carta válida para jogar.");

        int handSizeBefore = player.hand.size();
        draw(player, 1);

        // comprar cancela um uno declarado antes
        player.uno = false;

        // se a mão não cresceu, o monte e o descarte estavam vazios e não havia o que comprar
        boolean nothingToDraw = (handSizeBefore == player.hand.size());
        if (nothingToDraw) {
            note("Monte esgotado. " + player.name + " passou a vez.");
            advance(1);
            return;
        }

        // guarda qual foi a carta comprada, pois ela é a única que pode ser jogada agora
        Card drawnCard = player.hand.get(player.hand.size() - 1);
        drawnCardId = drawnCard.id();
        note(player.name + " comprou uma carta.");
    }

    // diz se o jogador tem pelo menos uma carta que pode jogar agora
    private boolean hasPlayableCard(Player player) {
        for (Card card : player.hand) {
            if (playable(player, card)) {
                return true;
            }
        }
        return false;
    }

    // diz se a carta pode ser jogada sobre o descarte atual
    boolean playable(Player player, Card card) {
        // o +4 só pode ser jogado quando o jogador não tem nenhuma carta da cor ativa
        if ("+4".equals(card.value())) {
            return !hasCardOfActiveColor(player);
        }

        Card top = discard.get(discard.size() - 1);

        boolean isWild = "wild".equals(card.color());          // curinga combina com tudo
        boolean sameColor = color.equals(card.color());        // mesma cor da mesa
        boolean sameValue = top.value().equals(card.value());  // mesmo número ou símbolo do topo

        return isWild || sameColor || sameValue;
    }

    // diz se o jogador tem alguma carta da cor ativa na mão
    private boolean hasCardOfActiveColor(Player player) {
        for (Card card : player.hand) {
            if (card.color().equals(color)) {
                return true;
            }
        }
        return false;
    }

    // tira cartas do monte e coloca na mão do jogador
    void draw(Player player, int count) {
        for (int i = 0; i < count; i++) {
            // se o monte acabou, reaproveita o descarte (precisa ter mais que a carta do topo)
            boolean deckIsEmpty = deck.isEmpty();
            boolean canRecycle = (discard.size() > 1);
            if (deckIsEmpty && canRecycle) {
                recycleDiscard();
            }

            // se mesmo assim não houver cartas, o jogador simplesmente não recebe nada
            if (!deck.isEmpty()) {
                Card drawnCard = deck.remove(deck.size() - 1);
                player.hand.add(drawnCard);
            }
        }
    }

    // devolve o descarte ao monte e embaralha, mantendo a carta do topo na mesa
    private void recycleDiscard() {
        Card top = discard.remove(discard.size() - 1);

        deck.addAll(discard);
        discard.clear();
        discard.add(top);

        Collections.shuffle(deck);
    }

    // calcula a posição do jogador que está "steps" casas à frente, respeitando o sentido do jogo
    int next(int steps) {
        // floorMod garante resultado entre 0 e (jogadores - 1) mesmo quando a conta dá negativa
        return Math.floorMod(turn + steps * direction, players.size());
    }

    // passa a vez e limpa os dados da vez que terminou
    private void advance(int steps) {
        // o uno vale só para a vez em que foi declarado
        players.get(turn).uno = false;

        turn = next(steps);
        drawnCardId = null;
    }

    // monta o estado da partida como um jogador específico deve enxergar (só a mão dele é revelada)
    State view(Player viewer) {
        boolean playing = PLAYING.equals(phase);
        boolean isViewersTurn = playing && (players.get(turn) == viewer);

        // ids das cartas jogáveis, só existem na vez do próprio jogador
        List<String> playableIds = new ArrayList<>();
        if (isViewersTurn) {
            for (Card card : viewer.hand) {
                // depois de comprar, apenas a carta comprada pode ser jogada
                boolean allowedAfterDraw = (drawnCardId == null || drawnCardId.equals(card.id()));

                if (allowedAfterDraw && playable(viewer, card)) {
                    playableIds.add(card.id());
                }
            }
        }

        // lista pública dos jogadores, mostrando só a quantidade de cartas de cada um
        List<PlayerView> playerViews = new ArrayList<>();
        for (Player player : players) {
            playerViews.add(new PlayerView(player.id, player.name, player.hand.size()));
        }

        // carta do topo do descarte (null se ainda não houver nenhuma)
        Card topCard = null;
        if (!discard.isEmpty()) {
            topCard = discard.get(discard.size() - 1);
        }

        // de quem é a vez (só existe durante a partida)
        String turnId = null;
        if (playing) {
            turnId = players.get(turn).id;
        }

        // a carta recém-comprada só é revelada para o jogador da vez
        String visibleDrawnCardId = null;
        if (isViewersTurn) {
            visibleDrawnCardId = drawnCardId;
        }

        // pode comprar: é a vez, ainda não comprou e não tem nenhuma carta jogável
        boolean canDraw = isViewersTurn && drawnCardId == null && playableIds.isEmpty();

        // pode passar: é a vez e já comprou uma carta
        boolean canPass = isViewersTurn && drawnCardId != null;

        return new State(
                code,
                phase,
                version,
                players.get(0).id,
                List.copyOf(playerViews),
                List.copyOf(viewer.hand),
                topCard,
                color,
                turnId,
                direction,
                deck.size(),
                winnerId,
                visibleDrawnCardId,
                viewer.uno,
                List.copyOf(playableIds),
                canDraw,
                canPass,
                List.copyOf(history));
    }

    // registra uma mensagem no histórico, guardando apenas as mais recentes
    void note(String message) {
        history.addFirst(message);

        while (history.size() > MAX_HISTORY) {
            history.removeLast();
        }
    }

    // nome da carta como aparece nas mensagens do histórico
    static String label(Card card) {
        return switch (card.value()) {
            case "skip" -> "bloqueio";
            case "reverse" -> "inversão";
            case "wild" -> "curinga";
            default -> card.value();
        };
    }

    // lança ErroJogo com a mensagem informada quando a condição não é verdadeira
    static void require(boolean condition, String message) throws ErroJogo {
        if (!condition) {
            throw new ErroJogo(message);
        }
    }
}
