package uno;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static uno.DadosJogo.*;

/**
 * testes das regras do jogo, do serviço e da segurança, sem usar rede.
 * não usa framework: cada verificação lança AssertionError se falhar,
 * e no final imprime a quantidade de verificações que passaram.
 *
 * check  = confere se uma condição é verdadeira
 * expect = confere se uma jogada inválida foi recusada com ErroJogo
 */

public final class TesteJogo {

    private static int checks;

    public static void main(String[] args) throws Exception {
        deck();
        actions();
        specialCards();
        purchases();
        randomGames();
        service();
        serialization();
        System.out.println("OK - " + checks + " verificações passaram.");
    }

    private static void deck() {
        List<Card> cards = Sala.newDeck();
        check(cards.size() == 108, "108 cartas");
        check(cards.stream().map(Card::id).distinct().count() == 108, "IDs únicos");

        for (String color : Sala.COLORS) {
            check(cards.stream().filter(c -> c.color().equals(color)).count() == 25, "25 cartas por cor");
        }

        check(cards.stream().filter(c -> c.color().equals("wild")).count() == 8, "8 curingas");
    }

    private static Sala game(int count) throws Exception {
        Sala room = new Sala("TESTE", count, "Kayke");
        for (int i = 1; i < count; i++) room.players.add(new Sala.Player("Jogador " + i));
        room.start(room.players.get(0));
        for (Sala.Player player : room.players) check(player.hand.size() == 7, "7 cartas iniciais");
        check(room.discard.get(0).value().matches("[0-9]"), "descarte inicial numérico");
        return room;
    }

    private static Card card(String color, String value) {
        return new Card(UUID.randomUUID().toString(), color, value);
    }

    private static void prepare(Sala room, String value) {
        room.color = "red";
        room.discard.clear();
        room.discard.add(card("red", "8"));
        room.players.get(0).hand.clear();
        room.players.get(0).hand.add(card("red", value));
        room.players.get(0).hand.add(card("blue", "2"));
        room.players.get(0).hand.add(card("green", "3"));
    }

    private static void actions() throws Exception {
        Sala room = game(3);
        prepare(room, "5");
        Sala.Player first = room.players.get(0);
        expect(() -> room.action(room.players.get(1), command(room, "draw", null, null)), "fora do turno");
        expect(() -> room.play(first, "inexistente", null), "carta de outra mão");
        expect(() -> room.play(first, first.hand.get(1).id(), null), "cor incompatível");
        check(first.hand.size() == 3 && room.turn == 0, "jogada recusada preserva estado");
        room.play(first, first.hand.get(0).id(), null);
        check(room.turn == 1 && first.hand.size() == 2, "turno avançou");

        Sala penalty = game(2);
        prepare(penalty, "5");
        penalty.players.get(0).hand.remove(2);
        penalty.play(penalty.players.get(0), penalty.players.get(0).hand.get(0).id(), null);
        check(penalty.players.get(0).hand.size() == 3, "penalidade UNO");

        Sala declared = game(2);
        prepare(declared, "5");
        declared.players.get(0).hand.remove(2);
        declared.action(declared.players.get(0), command(declared, "uno", null, null));
        declared.play(declared.players.get(0), declared.players.get(0).hand.get(0).id(), null);
        check(declared.players.get(0).hand.size() == 1, "UNO declarado");

        Sala winner = game(2);
        prepare(winner, "+2");
        winner.players.get(0).hand.subList(1, 3).clear();
        int before = winner.players.get(1).hand.size();
        winner.play(winner.players.get(0), winner.players.get(0).hand.get(0).id(), null);
        check(winner.phase.equals(Sala.FINISHED), "vitória");
        check(winner.players.get(1).hand.size() == before + 2, "compra aplicada na última carta");
        expect(() -> winner.action(winner.players.get(0), command(winner, "draw", null, null)), "partida encerrada");
    }

    private static void specialCards() throws Exception {
        for (String value : List.of("skip", "reverse", "+2")) {
            Sala room = game(3);
            prepare(room, value);
            int before = room.players.get(1).hand.size();
            room.play(room.players.get(0), room.players.get(0).hand.get(0).id(), null);
            check(room.turn == 2, "efeito " + value);
            if (value.equals("reverse")) check(room.direction == -1, "inverteu");
            if (value.equals("+2")) check(room.players.get(1).hand.size() == before + 2, "comprou duas");
        }

        Sala two = game(2);
        prepare(two, "reverse");
        two.play(two.players.get(0), two.players.get(0).hand.get(0).id(), null);
        check(two.turn == 0, "reverter com dois jogadores");

        Sala wild = game(3);
        prepare(wild, "5");
        Card four = card("wild", "+4");
        wild.players.get(0).hand.add(four);
        expect(() -> wild.play(wild.players.get(0), four.id(), "blue"), "+4 com cor atual");
        wild.players.get(0).hand.remove(0);
        expect(() -> wild.play(wild.players.get(0), four.id(), "purple"), "cor inválida");
        int before = wild.players.get(1).hand.size();
        wild.play(wild.players.get(0), four.id(), "blue");
        check(wild.color.equals("blue") && wild.players.get(1).hand.size() == before + 4, "curinga +4");
    }

    private static void purchases() throws Exception {
        Sala room = game(2);
        prepare(room, "5");
        expect(() -> room.buy(room.players.get(0)), "compra com carta válida");
        room.players.get(0).hand.remove(0);
        room.deck.add(card("red", "1"));
        room.buy(room.players.get(0));
        check(room.drawnCardId != null && room.turn == 0, "compra mantém turno");
        expect(() -> room.buy(room.players.get(0)), "compra duplicada");
        expect(() -> room.play(room.players.get(0), room.players.get(0).hand.get(0).id(), null), "somente carta comprada");
        room.action(room.players.get(0), command(room, "pass", null, null));
        check(room.turn == 1 && room.drawnCardId == null, "passar limpa compra");

        Sala recycled = game(2);
        recycled.deck.clear();
        Card top = recycled.discard.get(0);
        recycled.discard.add(0, card("blue", "4"));
        int before = recycled.players.get(0).hand.size();
        recycled.draw(recycled.players.get(0), 1);
        check(recycled.players.get(0).hand.size() == before + 1, "reciclagem");
        check(recycled.discard.size() == 1 && recycled.discard.get(0).equals(top), "preserva topo");

        Sala empty = game(2);
        prepare(empty, "5");
        empty.players.get(0).hand.remove(0);
        empty.deck.clear();
        empty.buy(empty.players.get(0));
        check(empty.turn == 1, "monte esgotado passa turno");
    }

    private static void randomGames() throws Exception {
        for (int count = 2; count <= 4; count++) {
            for (int round = 0; round < 30; round++) {
                Sala room = game(count);
                int moves = 0;
                while (room.phase.equals(Sala.PLAYING) && moves++ < 5000) {
                    Sala.Player player = room.players.get(room.turn);
                    State state = room.view(player);
                    if (state.playableIds().isEmpty()) {
                        if (state.canPass()) room.action(player, command(room, "pass", null, null));
                        else room.buy(player);
                    } else {
                        if (player.hand.size() == 2 && !player.uno) {
                            room.action(player, command(room, "uno", null, null));
                        }
                        room.play(player, state.playableIds().get(0), "blue");
                    }
                    int total = room.deck.size() + room.discard.size()
                            + room.players.stream().mapToInt(p -> p.hand.size()).sum();
                    check(total == 108, "conservação das cartas");
                }
                check(room.phase.equals(Sala.FINISHED), "simulação terminou");
            }
        }
    }

    private static void service() throws Exception {

        try (ServidorUno server = new ServidorUno(0)) {
            expect(() -> server.create(" ", 2), "nome vazio");
            expect(() -> server.create("Kayke", 5), "limite de jogadores");
            Session owner = server.create("Kayke", 2);
            expect(() -> server.join(owner.room(), "Kayke"), "nome repetido");
            Session guest = server.join(owner.room(), "Alana");
            expect(() -> server.join(owner.room(), "Extra"), "sala cheia");
            expect(() -> server.state("inválido"), "sessão inválida");
            State initial = server.state(owner.token());
            expect(() -> server.execute(new Command(guest.token(), "iniciar-guest", initial.version(), "start", null, null)), "somente criador inicia");
            Command start = new Command(owner.token(), "iniciar-owner", initial.version(), "start", null, null);
            State started = server.execute(start);
            check(started.hand().size() == 7 && server.state(guest.token()).hand().size() == 7, "mãos privadas");
            Set<String> myCards = new HashSet<>(started.hand().stream().map(Card::id).toList());
            check(server.state(guest.token()).hand().stream().noneMatch(c -> myCards.contains(c.id())), "não expõe mão alheia");
            check(server.execute(start).version() == started.version(), "repetição idempotente");
            expect(() -> server.execute(new Command(owner.token(), "stale-action", 0, "draw", null, null)), "versão antiga");

            CountDownLatch callback = new CountDownLatch(1);
            server.subscribe(owner.token(), value -> callback.countDown());
            check(callback.await(3, TimeUnit.SECONDS), "notificação de estado");
            long version = started.version();
            String action = started.canDraw() ? "draw" : "play";
            String cardId = started.playableIds().isEmpty() ? null : started.playableIds().get(0);
            AtomicInteger accepted = new AtomicInteger();
            ExecutorService workers = Executors.newFixedThreadPool(2);

            try {
                List<Future<?>> tasks = new ArrayList<>();
                for (int i = 0; i < 2; i++) {
                    String id = "concorrente-" + i;
                    tasks.add(workers.submit(() -> {
                        try {
                            server.execute(new Command(owner.token(), id, version, action, cardId, "blue"));
                            accepted.incrementAndGet();
                        } catch (ErroJogo expected) {}
                    }));
                }

                for (Future<?> task : tasks) task.get();
                check(accepted.get() == 1, "uma ação concorrente aceita");
                check(server.state(owner.token()).version() == version + 1, "versão avançou uma vez");
            } finally {
                workers.shutdownNow();
            }
            String json = ConversorJson.write(Map.of("texto", "aspas \" e quebra\n", "estado", started));
            check(json.contains("\\n") && json.contains("\\\""), "escape JSON");
        }
    }

    private static Command command(Sala room, String action, String cardId, String color) {
        return new Command("", UUID.randomUUID().toString(), room.version, action, cardId, color);
    }

    private static void serialization() throws Exception {
        var filter = Aplicacao.serializationFilter();
        try (ServidorUno server = new ServidorUno(0)) {
            Session session = server.create("Kayke", 2);
            server.join(session.room(), "Alana");
            State before = server.state(session.token());
            State state = server.execute(new Command(session.token(), "serializar-teste",
                    before.version(), "start", null, null));
            for (Object original : List.of(state, java.rmi.server.RemoteObject.toStub(server),
                    new ErroJogo("Jogada inválida"))) {
                var bytes = new java.io.ByteArrayOutputStream();
                try (var output = new java.io.ObjectOutputStream(bytes)) {
                    output.writeObject(original);
                }
                try (var input = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
                    input.setObjectInputFilter(filter);
                    check(input.readObject() != null, "contratos aceitos pelo filtro RMI");
                }
            }
        }
    }

    private interface Checked {
        void run() throws Exception;
    }

    private static void expect(Checked action, String label) throws Exception {
        try {
            action.run();
        } catch (ErroJogo expected) {
            checks++;
            return;
        }
        
        throw new AssertionError("Esperava recusa: " + label);
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }
}
