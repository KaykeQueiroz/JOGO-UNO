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

    // conta quantas verificações passaram
    private static int checks;

    // roda cada grupo de testes em ordem; se algum falhar, o programa termina com erro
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

    // o baralho tem 108 cartas, ids únicos, 25 por cor e 8 curingas
    private static void deck() {
        List<Card> cards = Sala.newDeck();
        check(cards.size() == 108, "108 cartas");
        check(cards.stream().map(Card::id).distinct().count() == 108, "IDs únicos");

        for (String color : Sala.COLORS) {
            check(cards.stream().filter(c -> c.color().equals(color)).count() == 25, "25 cartas por cor");
        }

        check(cards.stream().filter(c -> c.color().equals("wild")).count() == 8, "8 curingas");
    }

    // cria uma sala já iniciada, com 7 cartas por jogador e descarte inicial numérico
    private static Sala game(int count) throws Exception {
        Sala room = new Sala("TESTE", count, "Kayke");
        for (int i = 1; i < count; i++) room.players.add(new Sala.Player("Jogador " + i));
        room.start(room.players.get(0));
        for (Sala.Player player : room.players) check(player.hand.size() == 7, "7 cartas iniciais");
        check(room.discard.get(0).value().matches("[0-9]"), "descarte inicial numérico");
        return room;
    }

    // cria uma carta de teste com id único
    private static Card card(String color, String value) {
        return new Card(UUID.randomUUID().toString(), color, value);
    }

    // monta um cenário fixo: topo vermelho 8 e uma mão conhecida (carta testada, azul 2 e verde 3) para o primeiro jogador
    private static void prepare(Sala room, String value) {
        room.color = "red";
        room.discard.clear();
        room.discard.add(card("red", "8"));
        room.players.get(0).hand.clear();
        room.players.get(0).hand.add(card("red", value));
        room.players.get(0).hand.add(card("blue", "2"));
        room.players.get(0).hand.add(card("green", "3"));
    }

    // recusa jogadas inválidas (fora da vez, carta alheia, cor errada) sem alterar o estado,
    // e confere penalidade por esquecer o uno, uno declarado, vitória e partida encerrada
    private static void actions() throws Exception {
        Sala room = game(3);
        prepare(room, "5");

        Sala.Player first = room.players.get(0);

        // jogadas inválidas devem ser recusadas
        expect(() -> room.action(room.players.get(1), command(room, "draw", null, null)), "fora do turno");
        expect(() -> room.play(first, "inexistente", null), "carta de outra mão");
        expect(() -> room.play(first, first.hand.get(1).id(), null), "cor incompatível");
        check(first.hand.size() == 3 && room.turn == 0, "jogada recusada preserva estado");

        // jogada válida: a carta sai da mão e o turno avança
        room.play(first, first.hand.get(0).id(), null);
        check(room.turn == 1 && first.hand.size() == 2, "turno avançou");

        // ficar com uma carta sem ter declarado uno gera penalidade de duas cartas
        Sala penalty = game(2);

        prepare(penalty, "5");
        penalty.players.get(0).hand.remove(2);
        penalty.play(penalty.players.get(0), penalty.players.get(0).hand.get(0).id(), null);
        check(penalty.players.get(0).hand.size() == 3, "penalidade UNO");

        // declarando uno antes de jogar a penúltima carta, não há penalidade
        Sala declared = game(2);

        prepare(declared, "5");
        declared.players.get(0).hand.remove(2);
        declared.action(declared.players.get(0), command(declared, "uno", null, null));
        declared.play(declared.players.get(0), declared.players.get(0).hand.get(0).id(), null);
        check(declared.players.get(0).hand.size() == 1, "UNO declarado");

        // jogar a última carta encerra a partida, e o efeito dela (+2) ainda é aplicado ao próximo jogador
        Sala winner = game(2);

        prepare(winner, "+2");
        winner.players.get(0).hand.subList(1, 3).clear();
        int before = winner.players.get(1).hand.size();
        winner.play(winner.players.get(0), winner.players.get(0).hand.get(0).id(), null);
        check(winner.phase.equals(Sala.FINISHED), "vitória");
        check(winner.players.get(1).hand.size() == before + 2, "compra aplicada na última carta");
        expect(() -> winner.action(winner.players.get(0), command(winner, "draw", null, null)), "partida encerrada");
    }

    // efeitos de skip, reverse e +2, reverse com dois jogadores e regras do curinga +4
    private static void specialCards() throws Exception {
        
        // com três jogadores, os três efeitos pulam o jogador seguinte (o turno vai de 0 para 2)
        for (String value : List.of("skip", "reverse", "+2")) {
            Sala room = game(3);
            prepare(room, value);
            int before = room.players.get(1).hand.size();
            room.play(room.players.get(0), room.players.get(0).hand.get(0).id(), null);
            check(room.turn == 2, "efeito " + value);
            if (value.equals("reverse")) check(room.direction == -1, "inverteu");
            if (value.equals("+2")) check(room.players.get(1).hand.size() == before + 2, "comprou duas");
        }

        // com dois jogadores, reverse funciona como bloqueio e o mesmo jogador joga de novo
        Sala two = game(2);
        prepare(two, "reverse");
        two.play(two.players.get(0), two.players.get(0).hand.get(0).id(), null);
        check(two.turn == 0, "reverter com dois jogadores");

        // +4: recusado enquanto houver carta da cor atual ou se a cor escolhida for inválida, aceito nas demais condições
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

    // regras de compra: só compra sem jogada válida, uma vez por vez, só joga a carta comprada,
    // reciclagem do descarte quando o monte acaba e passagem de vez com monte esgotado
    private static void purchases() throws Exception {
        Sala room = game(2);
        prepare(room, "5");
        // comprar com carta jogável na mão é recusado; depois de comprar, o turno continua até jogar ou passar
        expect(() -> room.buy(room.players.get(0)), "compra com carta válida");
        room.players.get(0).hand.remove(0);
        room.deck.add(card("red", "1"));
        room.buy(room.players.get(0));
        check(room.drawnCardId != null && room.turn == 0, "compra mantém turno");
        expect(() -> room.buy(room.players.get(0)), "compra duplicada");
        expect(() -> room.play(room.players.get(0), room.players.get(0).hand.get(0).id(), null), "somente carta comprada");
        room.action(room.players.get(0), command(room, "pass", null, null));
        check(room.turn == 1 && room.drawnCardId == null, "passar limpa compra");

        // com o monte vazio, o descarte (menos a carta do topo) volta ao monte embaralhado
        Sala recycled = game(2);
        recycled.deck.clear();
        Card top = recycled.discard.get(0);
        recycled.discard.add(0, card("blue", "4"));
        int before = recycled.players.get(0).hand.size();
        recycled.draw(recycled.players.get(0), 1);
        check(recycled.players.get(0).hand.size() == before + 1, "reciclagem");
        check(recycled.discard.size() == 1 && recycled.discard.get(0).equals(top), "preserva topo");

        // sem cartas no monte nem para reciclar, a compra não acontece e a vez passa
        Sala empty = game(2);
        prepare(empty, "5");
        empty.players.get(0).hand.remove(0);
        empty.deck.clear();
        empty.buy(empty.players.get(0));
        check(empty.turn == 1, "monte esgotado passa turno");
    }

    // simula 90 partidas completas (30 para cada tamanho de mesa, de 2 a 4 jogadores),
    // conferindo a cada jogada que o total de cartas continua 108 e que toda partida termina
    private static void randomGames() throws Exception {
        for (int count = 2; count <= 4; count++) {
            // 30 partidas para cada tamanho de mesa
            for (int round = 0; round < 30; round++) {
                Sala room = game(count);
                int moves = 0;
                while (room.phase.equals(Sala.PLAYING) && moves++ < 5000) {
                    // o jogador da vez joga a primeira carta jogável; sem nenhuma, compra ou passa a vez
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
                    // nenhuma carta pode sumir nem aparecer: monte, descarte e mãos somam sempre 108
                    int total = room.deck.size() + room.discard.size()
                            + room.players.stream().mapToInt(p -> p.hand.size()).sum();
                    check(total == 108, "conservação das cartas");
                }
                check(room.phase.equals(Sala.FINISHED), "simulação terminou");
            }
        }
    }

    // testa o ServidorUno: validações de nome e sala, privacidade das mãos, pedido repetido
    // que não joga duas vezes, versão antiga recusada, callback e duas ações simultâneas
    // (só uma deve ser aceita), além do escape de caracteres no json
    private static void service() throws Exception {

        try (ServidorUno server = new ServidorUno(0)) {
            // validações de criação e entrada na sala
            expect(() -> server.create(" ", 2), "nome vazio");
            expect(() -> server.create("Kayke", 5), "limite de jogadores");
            Session owner = server.create("Kayke", 2);
            expect(() -> server.join(owner.room(), "Kayke"), "nome repetido");
            Session guest = server.join(owner.room(), "Alana");
            expect(() -> server.join(owner.room(), "Extra"), "sala cheia");
            expect(() -> server.state("inválido"), "sessão inválida");
            // só o criador pode iniciar, e depois do início cada jogador vê apenas a própria mão
            State initial = server.state(owner.token());
            expect(() -> server.execute(new Command(guest.token(), "iniciar-guest", initial.version(), "start", null, null)), "somente criador inicia");
            Command start = new Command(owner.token(), "iniciar-owner", initial.version(), "start", null, null);
            State started = server.execute(start);
            check(started.hand().size() == 7 && server.state(guest.token()).hand().size() == 7, "mãos privadas");
            Set<String> myCards = new HashSet<>(started.hand().stream().map(Card::id).toList());
            check(server.state(guest.token()).hand().stream().noneMatch(c -> myCards.contains(c.id())), "não expõe mão alheia");
            // repetir o mesmo pedido não joga de novo, e uma versão antiga é recusada
            check(server.execute(start).version() == started.version(), "repetição idempotente");
            expect(() -> server.execute(new Command(owner.token(), "stale-action", 0, "draw", null, null)), "versão antiga");

            // o ouvinte inscrito deve receber o estado em até 3 segundos
            CountDownLatch callback = new CountDownLatch(1);
            server.subscribe(owner.token(), value -> callback.countDown());
            check(callback.await(3, TimeUnit.SECONDS), "notificação de estado");
            // duas threads enviam uma ação ao mesmo tempo com a mesma versão: apenas uma pode ser aceita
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
            // o json precisa proteger aspas e quebras de linha
            String json = ConversorJson.write(Map.of("texto", "aspas \" e quebra\n", "estado", started));
            check(json.contains("\\n") && json.contains("\\\""), "escape JSON");
        }
    }

    // monta um comando de teste usando a versão atual da sala
    private static Command command(Sala room, String action, String cardId, String color) {
        return new Command("", UUID.randomUUID().toString(), room.version, action, cardId, color);
    }

    // confere que o filtro de segurança do rmi aceita os tipos do contrato (state, stub e erro)
    private static void serialization() throws Exception {
        // serializa e desserializa cada objeto usando o mesmo filtro de segurança da aplicação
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

    // trecho de código de teste que pode lançar qualquer exceção
    private interface Checked {
        void run() throws Exception;
    }

    // confere que a ação foi recusada com ErroJogo; se não for recusada, o teste falha
    private static void expect(Checked action, String label) throws Exception {
        try {
            action.run();
        } catch (ErroJogo expected) {
            checks++;
            return;
        }
        
        throw new AssertionError("Esperava recusa: " + label);
    }

    // confere que a condição é verdadeira; senão o teste falha com a mensagem informada
    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }
}
