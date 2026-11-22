package uno;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.*;
import java.util.concurrent.*;
import static uno.DadosJogo.*;

/** Serializa as alterações e entrega callbacks fora da seção crítica. */
public final class ServidorUno extends UnicastRemoteObject implements ServicoUno, AutoCloseable {
    private record Membership(Sala room, Sala.Player player) {}
    private final Map<String, Sala> rooms = new HashMap<>();
    private final Map<String, Membership> sessions = new HashMap<>();
    private final Map<String, OuvinteJogo> callbacks = new HashMap<>();
    private final ExecutorService notifications = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "uno-callbacks");
        thread.setDaemon(true);
        return thread;
    });

    public ServidorUno(int port) throws RemoteException {
        super(port);
    }

    @Override
    public synchronized Session create(String name, int capacity) throws ErroJogo {
        cleanup();
        Sala.require(rooms.size() < 100, "Limite de salas atingido. Tente mais tarde.");
        Sala.require(capacity >= 2 && capacity <= 4, "Escolha entre dois e quatro jogadores.");
        name = validName(name);
        String code;
        do {
            code = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        } while (rooms.containsKey(code));
        Sala room = new Sala(code, capacity, name);
        rooms.put(code, room);
        return register(room, room.players.get(0));
    }

    @Override
    public synchronized Session join(String code, String name) throws ErroJogo {
        cleanup();
        Sala room = rooms.get(code == null ? "" : code.trim().toUpperCase(Locale.ROOT));
        Sala.require(room != null, "Sala não encontrada.");
        Sala.require(Sala.WAITING.equals(room.phase), "Esta sala já iniciou a partida.");
        Sala.require(room.players.size() < room.capacity, "A sala está cheia.");
        name = validName(name);
        for (Sala.Player player : room.players) {
            Sala.require(!player.name.equalsIgnoreCase(name), "Este nome já está na sala.");
        }
        Sala.Player player = new Sala.Player(name);
        room.players.add(player);
        Session session = register(room, player);
        room.note(name + " entrou na sala.");
        changed(room);
        return session;
    }

    private Session register(Sala room, Sala.Player player) {
        sessions.put(player.token, new Membership(room, player));
        return new Session(player.token, room.code, player.id);
    }

    @Override
    public synchronized State state(String token) throws ErroJogo {
        Membership member = member(token);
        return member.room.view(member.player);
    }

    @Override
    public synchronized State execute(Command command) throws ErroJogo {
        Sala.require(command != null, "Comando obrigatório.");
        Membership member = member(command.token());
        Sala room = member.room;
        Sala.Player player = member.player;
        Sala.require(command.requestId() != null && command.requestId().length() >= 8
                && command.requestId().length() <= 80, "Identificador da ação inválido.");
        // Repetir a mesma requisição não executa uma segunda jogada.
        if (player.requests.contains(command.requestId())) return room.view(player);
        Sala.require(command.version() == room.version, "A partida mudou. Atualize e tente novamente.");
        Sala.require(command.action() != null, "Informe a ação.");
        room.action(player, command);
        player.requests.add(command.requestId());
        if (player.requests.size() > 256) player.requests.remove(player.requests.iterator().next());
        changed(room);
        return room.view(player);
    }

    @Override
    public synchronized void subscribe(String token, OuvinteJogo callback) throws ErroJogo {
        Membership member = member(token);
        Sala.require(callback != null, "Callback obrigatório.");
        callbacks.put(token, callback);
        send(token, callback, member.room.view(member.player));
    }

    @Override
    public synchronized void unsubscribe(String token, OuvinteJogo callback) {
        callbacks.remove(token, callback);
    }

    private void changed(Sala room) {
        room.version++;
        room.touchedAt = System.currentTimeMillis();
        for (Sala.Player player : room.players) {
            OuvinteJogo callback = callbacks.get(player.token);
            if (callback != null) send(player.token, callback, room.view(player));
        }
    }

    private void send(String token, OuvinteJogo callback, State view) {
        notifications.execute(() -> {
            try {
                callback.updated(view);
            } catch (RemoteException e) {
                synchronized (ServidorUno.this) {
                    callbacks.remove(token, callback);
                }
                System.err.println("Cliente desconectado. A sessão pode ser retomada.");
            }
        });
    }

    private Membership member(String token) throws ErroJogo {
        cleanup();
        Membership member = sessions.get(token);
        Sala.require(member != null, "Sessão inválida ou expirada.");
        member.room.touchedAt = System.currentTimeMillis();
        return member;
    }

    private static String validName(String name) throws ErroJogo {
        Sala.require(name != null, "Informe seu nome.");
        name = name.strip();
        Sala.require(!name.isEmpty() && name.length() <= 20
                && name.codePoints().noneMatch(Character::isISOControl), "Use um nome com 1 a 20 caracteres.");
        return name;
    }

    private void cleanup() {
        long cutoff = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(2);
        Set<Sala> expired = new HashSet<>();
        rooms.values().removeIf(room -> {
            if (room.touchedAt < cutoff) {
                expired.add(room);
                return true;
            }
            return false;
        });
        sessions.entrySet().removeIf(entry -> {
            if (!expired.contains(entry.getValue().room)) return false;
            callbacks.remove(entry.getKey());
            return true;
        });
    }

    @Override
    public void close() {
        notifications.shutdownNow();
        try {
            UnicastRemoteObject.unexportObject(this, true);
        } catch (java.rmi.NoSuchObjectException ignored) {
            // O encerramento pode ser solicitado mais de uma vez.
        }
    }
}
