package uno;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.*;
import java.util.concurrent.*;
import static uno.DadosJogo.*;

/**
 * representa o servidor do jogo.
 *
 * valida os pedidos/tokens e mantém o estado das salas e dos jogadores.
 * o servidor atualiza o estado e agenda callbacks para a jogada
 * 
 * Os métodos são synchronized para evitar que várias pessoas alterem as salas
 * ao mesmo tempo. As notificações são enviadas separadamente, para que um
 * cliente lento não atrapalhe os outros jogadores.
 */

public final class ServidorUno extends UnicastRemoteObject implements ServicoUno, AutoCloseable {

    // limites do servidor
    private static final int MAX_ROOMS = 100;                 // máximo de salas ao mesmo tempo
    private static final int MAX_STORED_REQUESTS = 256;       // pedidos lembrados por jogador
    private static final int MIN_REQUEST_ID_LENGTH = 8;
    private static final int MAX_REQUEST_ID_LENGTH = 80;
    private static final int MAX_NAME_LENGTH = 20;
    private static final long ROOM_IDLE_HOURS = 2;            // sala parada por esse tempo é removida

    // liga uma sessão à sala e ao jogador a quem ela pertence
    private record Membership(Sala room, Sala.Player player) {}

    private final Map<String, Sala> rooms = new HashMap<>();                // código da sala -> sala
    private final Map<String, Membership> sessions = new HashMap<>();       // token -> sala e jogador
    private final Map<String, OuvinteJogo> callbacks = new HashMap<>();     // token -> ouvinte inscrito

    // fila de uma única thread que entrega as atualizações, na ordem em que foram geradas
    private final ExecutorService notifications = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "uno-callbacks");
        thread.setDaemon(true);  // não impede o programa de encerrar
        return thread;
    });

    public ServidorUno(int port) throws RemoteException {
        super(port);
    }

    // cria uma sala nova e já coloca quem criou como primeiro jogador
    @Override
    public synchronized Session create(String name, int capacity) throws ErroJogo {

        // antes de tudo, remove as salas abandonadas
        cleanup();

        boolean roomLimitReached = (rooms.size() >= MAX_ROOMS);
        Sala.require(!roomLimitReached, "Limite de salas atingido. Tente mais tarde.");

        boolean validCapacity = (capacity >= 2 && capacity <= 4);
        Sala.require(validCapacity, "Escolha entre dois e quatro jogadores.");

        name = validName(name);

        // gera um código de 6 caracteres e repete se por acaso ele já existir
        String code;
        
        do {
            code = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        } while (rooms.containsKey(code));

        Sala room = new Sala(code, capacity, name);
        rooms.put(code, room);

        Sala.Player owner = room.players.get(0);
        return register(room, owner);
    }

    // coloca um novo jogador em uma sala que ainda não começou
    @Override
    public synchronized Session join(String code, String name) throws ErroJogo {
        cleanup();

        // aceita o código em minúsculas e com espaços nas pontas
        String normalizedCode = "";
        if (code != null) {
            normalizedCode = code.trim().toUpperCase(Locale.ROOT);
        }

        Sala room = rooms.get(normalizedCode);
        Sala.require(room != null, "Sala não encontrada.");

        boolean stillWaiting = Sala.WAITING.equals(room.phase);
        Sala.require(stillWaiting, "Esta sala já iniciou a partida.");

        boolean hasFreeSeat = (room.players.size() < room.capacity);
        Sala.require(hasFreeSeat, "A sala está cheia.");

        name = validName(name);

        // não permite dois jogadores com o mesmo nome na mesma sala (maiúsculas não importam)
        for (Sala.Player existing : room.players) {
            boolean sameName = existing.name.equalsIgnoreCase(name);
            Sala.require(!sameName, "Este nome já está na sala.");
        }

        Sala.Player newPlayer = new Sala.Player(name);
        room.players.add(newPlayer);

        Session session = register(room, newPlayer);
        room.note(name + " entrou na sala.");

        // avisa os outros jogadores que alguém entrou
        changed(room);
        return session;
    }

    // guarda a sessão do jogador e devolve os dados que ele usará nas próximas chamadas
    private Session register(Sala room, Sala.Player player) {
        sessions.put(player.token, new Membership(room, player));
        return new Session(player.token, room.code, player.id);
    }

    // devolve o estado atual da partida para o dono do token
    @Override
    public synchronized State state(String token) throws ErroJogo {
        Membership member = member(token);
        return member.room().view(member.player());
    }

    @Override
    public synchronized void leave(String token) throws ErroJogo {
        cleanup();
        // Repetir a saída após perder uma resposta não deve produzir erro.
        Membership member = sessions.remove(token);
        if (member == null) return;
        callbacks.remove(token);
        Sala room = member.room();
        room.leave(member.player());
        if (room.players.isEmpty()) {
            rooms.remove(room.code);
        } else {
            changed(room);
        }
    }

    // valida e executa uma ação de um jogador
    @Override
    public synchronized State execute(Command command) throws ErroJogo {
        Sala.require(command != null, "Comando obrigatório.");

        Membership member = member(command.token());
        Sala room = member.room();
        Sala.Player player = member.player();

        // o identificador do pedido precisa existir e ter um tamanho razoável
        String requestId = command.requestId();
        boolean hasRequestId = (requestId != null);
        boolean validRequestId = hasRequestId
                && requestId.length() >= MIN_REQUEST_ID_LENGTH
                && requestId.length() <= MAX_REQUEST_ID_LENGTH;
        Sala.require(validRequestId, "Identificador da ação inválido.");

        // se este mesmo pedido já foi executado, apenas devolve o estado, sem jogar de novo
        boolean alreadyExecuted = player.requests.contains(requestId);
        if (alreadyExecuted) {
            return room.view(player);
        }

        // a tela do jogador precisa estar na mesma versão da partida
        boolean sameVersion = (command.version() == room.version);
        Sala.require(sameVersion, "A partida mudou. Atualize e tente novamente.");

        Sala.require(command.action() != null, "Informe a ação.");

        // aplica a regra do jogo (se a jogada for inválida, lança ErroJogo aqui)
        room.action(player, command);

        // só depois do sucesso o pedido é lembrado
        player.requests.add(requestId);

        // mantém a lista limitada, descartando o pedido mais antigo
        if (player.requests.size() > MAX_STORED_REQUESTS) {
            String oldestRequest = player.requests.iterator().next();
            player.requests.remove(oldestRequest);
        }

        // sobe a versão e avisa todos os jogadores da sala
        changed(room);
        return room.view(player);
    }

    // inscreve um ouvinte para receber as atualizações da partida
    @Override
    public synchronized void subscribe(String token, OuvinteJogo callback) throws ErroJogo {
        Membership member = member(token);
        Sala.require(callback != null, "Callback obrigatório.");

        callbacks.put(token, callback);

        // já envia o estado atual para o ouvinte não começar no escuro
        State currentState = member.room().view(member.player());
        send(token, callback, currentState);
    }

    // cancela a inscrição (só remove se o ouvinte guardado for o mesmo que foi informado)
    @Override
    public synchronized void unsubscribe(String token, OuvinteJogo callback) {
        callbacks.remove(token, callback);
    }

    // registra que a sala mudou e avisa cada jogador inscrito
    private void changed(Sala room) {
        room.version++;
        room.touchedAt = System.currentTimeMillis();

        for (Sala.Player player : room.players) {
            OuvinteJogo callback = callbacks.get(player.token);

            // quem não está inscrito simplesmente não recebe aviso
            if (callback != null) {
                State view = room.view(player);
                send(player.token, callback, view);
            }
        }
    }

    // agenda a entrega do estado ao ouvinte, sem bloquear quem chamou
    private void send(String token, OuvinteJogo callback, State view) {
        Runnable delivery = () -> {
            try {
                callback.updated(view);
            } catch (RemoteException e) {
                // falha na entrega: remove o ouvinte para não tentar de novo (o jogador pode se reconectar)
                synchronized (ServidorUno.this) {
                    callbacks.remove(token, callback);
                }
                System.err.println("Cliente desconectado. A sessão pode ser retomada.");
            }
        };

        notifications.execute(delivery);
    }

    // encontra a sessão do token e marca a sala como usada agora
    private Membership member(String token) throws ErroJogo {
        cleanup();

        Membership member = sessions.get(token);
        Sala.require(member != null, "Sessão inválida ou expirada.");

        member.room().touchedAt = System.currentTimeMillis();
        return member;
    }

    // confere o nome do jogador e devolve ele sem espaços nas pontas
    private static String validName(String name) throws ErroJogo {
        Sala.require(name != null, "Informe seu nome.");

        name = name.strip();

        boolean notEmpty = !name.isEmpty();
        boolean notTooLong = (name.length() <= MAX_NAME_LENGTH);
        boolean valid = notEmpty && notTooLong && !hasControlCharacter(name);
        Sala.require(valid, "Use um nome com 1 a 20 caracteres.");

        return name;
    }

    // diz se o texto tem caracteres invisíveis de controle (quebra de linha, tabulação etc.)
    private static boolean hasControlCharacter(String text) {
        int index = 0;
        while (index < text.length()) {
            int codePoint = text.codePointAt(index);
            if (Character.isISOControl(codePoint)) {
                return true;
            }
            index += Character.charCount(codePoint);
        }
        return false;
    }

    // remove salas paradas há muito tempo e as sessões e ouvintes ligados a elas
    private void cleanup() {
        long limit = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(ROOM_IDLE_HOURS);

        // primeiro remove as salas vencidas, lembrando quais foram
        Set<Sala> expiredRooms = new HashSet<>();
        Iterator<Sala> roomIterator = rooms.values().iterator();
        while (roomIterator.hasNext()) {
            Sala room = roomIterator.next();

            if (room.touchedAt < limit) {
                expiredRooms.add(room);
                roomIterator.remove();
            }
        }

        // depois remove as sessões que pertenciam a essas salas
        Iterator<Map.Entry<String, Membership>> sessionIterator = sessions.entrySet().iterator();
        while (sessionIterator.hasNext()) {
            Map.Entry<String, Membership> entry = sessionIterator.next();
            Sala roomOfSession = entry.getValue().room();

            if (expiredRooms.contains(roomOfSession)) {
                callbacks.remove(entry.getKey());
                sessionIterator.remove();
            }
        }
    }

    // encerra o servidor: para a fila de notificações e deixa de aceitar chamadas remotas
    @Override
    public void close() {
        notifications.shutdownNow();

        try {
            UnicastRemoteObject.unexportObject(this, true);
        } catch (java.rmi.NoSuchObjectException ignored) {
            // o encerramento pode ser pedido mais de uma vez, então este erro é esperado
        }
    }
}
