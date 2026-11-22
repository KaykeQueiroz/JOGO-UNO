package uno;

import java.util.*;
import static uno.DadosJogo.*;

/** Estado protegido pelo monitor do serviço. Somente o servidor altera as mãos. */
final class Sala {
    static final List<String> COLORS = List.of("red", "yellow", "green", "blue");
    static final String WAITING = "WAITING";
    static final String PLAYING = "PLAYING";
    static final String FINISHED = "FINISHED";

    static final class Player {
        final String id = UUID.randomUUID().toString();
        final String token = UUID.randomUUID().toString();
        final String name;
        final List<Card> hand = new ArrayList<>();
        final LinkedHashSet<String> requests = new LinkedHashSet<>();
        boolean uno;

        Player(String name) {
            this.name = name;
        }
    }

    final String code;
    final int capacity;
    final List<Player> players = new ArrayList<>();
    final List<Card> deck = new ArrayList<>();
    final List<Card> discard = new ArrayList<>();
    final LinkedList<String> history = new LinkedList<>();
    String phase = WAITING;
    String color = "red";
    String drawnCardId;
    String winnerId;
    int turn;
    int direction = 1;
    long version;
    long touchedAt = System.currentTimeMillis();

    Sala(String code, int capacity, String name) {
        this.code = code;
        this.capacity = capacity;
        players.add(new Player(name));
        note(name + " criou a sala.");
    }

    static List<Card> newDeck() {
        List<Card> cards = new ArrayList<>();
        for (String color : COLORS) {
            cards.add(card(color, "0"));
            for (String value : List.of("1", "2", "3", "4", "5", "6", "7", "8", "9",
                    "skip", "reverse", "+2")) {
                cards.add(card(color, value));
                cards.add(card(color, value));
            }
        }
        for (int i = 0; i < 4; i++) {
            cards.add(card("wild", "wild"));
            cards.add(card("wild", "+4"));
        }
        Collections.shuffle(cards);
        return cards;
    }

    private static Card card(String color, String value) {
        return new Card(UUID.randomUUID().toString(), color, value);
    }

    void start(Player player) throws ErroJogo {
        require(player == players.get(0), "Somente quem criou a sala pode iniciar.");
        require(!PLAYING.equals(phase), "A partida já começou.");
        require(players.size() >= 2, "Aguarde pelo menos dois jogadores.");
        deck.clear();
        deck.addAll(newDeck());
        discard.clear();
        history.clear();
        players.forEach(p -> {
            p.hand.clear();
            p.uno = false;
        });
        for (int i = 0; i < 7; i++) {
            for (Player participant : players) draw(participant, 1);
        }
        int first = 0;
        while (!deck.get(first).value().matches("[0-9]")) first++;
        Card top = deck.remove(first);
        discard.add(top);
        color = top.color();
        turn = 0;
        direction = 1;
        winnerId = null;
        drawnCardId = null;
        phase = PLAYING;
        note("Partida iniciada. " + players.get(turn).name + " começa.");
    }

    void action(Player player, Command command) throws ErroJogo {
        if ("start".equals(command.action())) {
            start(player);
            return;
        }
        require(PLAYING.equals(phase), "A partida não está em andamento.");
        require(players.get(turn) == player, "Aguarde sua vez.");
        switch (command.action()) {
            case "play" -> play(player, command.cardId(), command.color());
            case "draw" -> buy(player);
            case "pass" -> {
                require(drawnCardId != null, "Compre uma carta antes de passar.");
                note(player.name + " passou a vez.");
                advance(1);
            }
            case "uno" -> {
                require(player.hand.size() == 2, "Declare UNO antes de jogar a penúltima carta.");
                require(!player.uno, "UNO já declarado.");
                player.uno = true;
                note(player.name + " declarou UNO.");
            }
            default -> throw new ErroJogo("Ação desconhecida.");
        }
    }

    void play(Player player, String cardId, String chosenColor) throws ErroJogo {
        Card card = player.hand.stream().filter(c -> c.id().equals(cardId)).findFirst()
                .orElseThrow(() -> new ErroJogo("Esta carta não pertence à sua mão."));
        require(drawnCardId == null || drawnCardId.equals(cardId),
                "Você só pode jogar a carta que acabou de comprar.");
        require(playable(player, card), "A carta não combina com o descarte.");
        String nextColor = card.color();
        if ("wild".equals(card.color())) {
            require(COLORS.contains(chosenColor), "Escolha uma cor válida.");
            nextColor = chosenColor;
        }

        player.hand.remove(card);
        discard.add(card);
        color = nextColor;
        note(player.name + " jogou " + label(card) + ".");
        if (player.hand.size() == 1 && !player.uno) {
            draw(player, 2);
            note(player.name + " esqueceu o UNO e comprou duas cartas.");
        }

        int steps = 1;
        if ("reverse".equals(card.value())) {
            direction *= -1;
            if (players.size() == 2) steps = 2;
        }
        if ("skip".equals(card.value())) steps = 2;
        if ("+2".equals(card.value()) || "+4".equals(card.value())) {
            Player target = players.get(next(1));
            int quantity = "+2".equals(card.value()) ? 2 : 4;
            draw(target, quantity);
            note(target.name + " comprou " + quantity + " cartas e perdeu a vez.");
            steps = 2;
        }
        if (player.hand.isEmpty()) {
            winnerId = player.id;
            phase = FINISHED;
            drawnCardId = null;
            note(player.name + " venceu a partida!");
            return;
        }
        advance(steps);
    }

    void buy(Player player) throws ErroJogo {
        require(drawnCardId == null, "Você já comprou nesta vez.");
        require(player.hand.stream().noneMatch(c -> playable(player, c)),
                "Você tem uma carta válida para jogar.");
        int before = player.hand.size();
        draw(player, 1);
        player.uno = false;
        if (before == player.hand.size()) {
            note("Monte esgotado. " + player.name + " passou a vez.");
            advance(1);
            return;
        }
        drawnCardId = player.hand.get(player.hand.size() - 1).id();
        note(player.name + " comprou uma carta.");
    }

    boolean playable(Player player, Card card) {
        if ("+4".equals(card.value())) {
            return player.hand.stream().noneMatch(c -> c.color().equals(color));
        }
        Card top = discard.get(discard.size() - 1);
        return "wild".equals(card.color()) || color.equals(card.color())
                || top.value().equals(card.value());
    }

    void draw(Player player, int count) {
        for (int i = 0; i < count; i++) {
            if (deck.isEmpty() && discard.size() > 1) {
                Card top = discard.remove(discard.size() - 1);
                deck.addAll(discard);
                discard.clear();
                discard.add(top);
                Collections.shuffle(deck);
            }
            if (!deck.isEmpty()) player.hand.add(deck.remove(deck.size() - 1));
        }
    }

    int next(int steps) {
        return Math.floorMod(turn + steps * direction, players.size());
    }

    private void advance(int steps) {
        players.get(turn).uno = false;
        turn = next(steps);
        drawnCardId = null;
    }

    State view(Player viewer) {
        boolean playing = PLAYING.equals(phase);
        boolean mine = playing && players.get(turn) == viewer;
        List<String> playable = mine
                ? viewer.hand.stream()
                    .filter(c -> drawnCardId == null || drawnCardId.equals(c.id()))
                    .filter(c -> playable(viewer, c)).map(Card::id).toList()
                : List.of();
        return new State(code, phase, version, players.get(0).id,
                players.stream().map(p -> new PlayerView(p.id, p.name, p.hand.size())).toList(),
                List.copyOf(viewer.hand),
                discard.isEmpty() ? null : discard.get(discard.size() - 1),
                color, playing ? players.get(turn).id : null, direction, deck.size(),
                winnerId, mine ? drawnCardId : null, viewer.uno, playable,
                mine && drawnCardId == null && playable.isEmpty(),
                mine && drawnCardId != null, List.copyOf(history));
    }

    void note(String message) {
        history.addFirst(message);
        while (history.size() > 12) history.removeLast();
    }

    static String label(Card card) {
        return switch (card.value()) {
            case "skip" -> "bloqueio";
            case "reverse" -> "inversão";
            case "wild" -> "curinga";
            default -> card.value();
        };
    }

    static void require(boolean condition, String message) throws ErroJogo {
        if (!condition) throw new ErroJogo(message);
    }
}
