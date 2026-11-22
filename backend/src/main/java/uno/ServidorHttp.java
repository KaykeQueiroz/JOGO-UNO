package uno;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.*;
import java.util.concurrent.*;
import static uno.DadosJogo.*;

/** Traduz as ações HTTP para chamadas RMI e callbacks para eventos SSE. */
public final class ServidorHttp implements AutoCloseable {
    private static final Set<String> ASSETS = Set.of("index.html", "style.css", "app.js", "animations.js");
    private final ServicoUno service;
    private final HttpServer http;
    private final Path frontend;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore streams = new Semaphore(400);
    private final Set<Feed> feeds = ConcurrentHashMap.newKeySet();

    private static final class Feed extends UnicastRemoteObject implements OuvinteJogo {
        final ArrayBlockingQueue<State> queue = new ArrayBlockingQueue<>(1);

        Feed() throws RemoteException {
            super(0);
        }

        @Override
        public void updated(State state) {
            // O estado é completo. Um consumidor lento recebe a versão mais recente.
            queue.poll();
            queue.offer(state);
        }
    }

    public ServidorHttp(ServicoUno service, String host, int port, Path frontend) throws IOException {
        this.service = service;
        this.frontend = frontend.toAbsolutePath().normalize();
        http = HttpServer.create(new InetSocketAddress(host, port), 32);
        http.setExecutor(workers);
        http.createContext("/", this::handle);
    }

    public void start() {
        http.start();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String origin = exchange.getRequestHeaders().getFirst("Origin");
            String host = exchange.getRequestHeaders().getFirst("Host");
            if (origin != null && !origin.equals("http://" + host)) {
                respond(exchange, 403, Map.of("error", "Origem não permitida."));
                return;
            }
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/api/events")) {
                events(exchange);
                return;
            }
            if (path.startsWith("/api/")) {
                api(exchange, path);
                return;
            }
            staticFile(exchange, path);
        } catch (ErroJogo | IllegalArgumentException e) {
            respond(exchange, 400, Map.of("error", e.getMessage() == null ? "Pedido inválido." : e.getMessage()));
        } catch (RemoteException e) {
            System.err.println("Falha de comunicação RMI: " + e.getMessage());
            respond(exchange, 503, Map.of("error", "O servidor do jogo está indisponível."));
        } catch (Exception e) {
            System.err.println("Erro HTTP: " + e);
            respond(exchange, 500, Map.of("error", "Não foi possível concluir a operação."));
        } finally {
            exchange.close();
        }
    }

    private void api(HttpExchange exchange, String path) throws Exception {
        if (path.equals("/api/health") && exchange.getRequestMethod().equals("GET")) {
            respond(exchange, 200, Map.of("status", "ok"));
            return;
        }
        if (path.equals("/api/state") && exchange.getRequestMethod().equals("GET")) {
            respond(exchange, 200, service.state(token(exchange)));
            return;
        }
        if (!exchange.getRequestMethod().equals("POST")) {
            respond(exchange, 405, Map.of("error", "Método não permitido."));
            return;
        }
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        Sala.require(type != null && type.startsWith("application/x-www-form-urlencoded"),
                "Envie os dados como formulário.");
        byte[] body = exchange.getRequestBody().readNBytes(8193);
        if (body.length > 8192) {
            respond(exchange, 413, Map.of("error", "Pedido muito grande."));
            return;
        }
        Map<String, String> form = decode(new String(body, StandardCharsets.UTF_8));
        Object response = switch (path) {
            case "/api/rooms" -> service.create(form.get("name"), Integer.parseInt(form.getOrDefault("capacity", "4")));
            case "/api/join" -> service.join(form.get("room"), form.get("name"));
            case "/api/actions" -> service.execute(new Command(token(exchange),
                    form.get("requestId"), Long.parseLong(form.getOrDefault("version", "-1")),
                    form.get("action"), form.get("cardId"), form.get("color")));
            default -> null;
        };
        if (response == null) respond(exchange, 404, Map.of("error", "Rota não encontrada."));
        else respond(exchange, 200, response);
    }

    private void events(HttpExchange exchange) throws Exception {
        if (!exchange.getRequestMethod().equals("GET")) {
            respond(exchange, 405, Map.of("error", "Método não permitido."));
            return;
        }
        String token = decode(exchange.getRequestURI().getRawQuery()).get("token");
        service.state(token);
        if (!streams.tryAcquire()) {
            respond(exchange, 503, Map.of("error", "Limite de conexões atingido."));
            return;
        }
        Feed feed = null;
        try {
            feed = new Feed();
            feeds.add(feed);
            service.subscribe(token, feed);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            // A leitura inicial recupera alterações ocorridas durante a inscrição.
            writeEvent(out, service.state(token));
            while (!Thread.currentThread().isInterrupted()) {
                State state = feed.queue.poll(15, TimeUnit.SECONDS);
                if (state == null) out.write(": keep-alive\n\n".getBytes(StandardCharsets.UTF_8));
                else writeEvent(out, state);
                out.flush();
            }
        } catch (IOException ignored) {
            // EventSource volta a se conectar quando a aba recupera a rede.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (feed != null) {
                try {
                    service.unsubscribe(token, feed);
                } catch (RemoteException ignored) {}
                feeds.remove(feed);
                try {
                    UnicastRemoteObject.unexportObject(feed, true);
                } catch (java.rmi.NoSuchObjectException ignored) {}
            }
            streams.release();
        }
    }

    private static void writeEvent(OutputStream out, State state) throws IOException {
        String event = "id: " + state.version() + "\ndata: " + ConversorJson.write(state) + "\n\n";
        out.write(event.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private void staticFile(HttpExchange exchange, String path) throws IOException {
        if (!exchange.getRequestMethod().equals("GET")) {
            respond(exchange, 405, Map.of("error", "Método não permitido."));
            return;
        }
        String name = path.equals("/") ? "index.html" : path.substring(1);
        if (!ASSETS.contains(name)) {
            respond(exchange, 404, Map.of("error", "Arquivo não encontrado."));
            return;
        }
        Path file = frontend.resolve(name);
        if (!Files.isRegularFile(file)) {
            respond(exchange, 404, Map.of("error", "Abra o servidor na pasta do projeto."));
            return;
        }
        String contentType = name.endsWith(".css") ? "text/css" : name.endsWith(".js")
                ? "text/javascript" : "text/html";
        byte[] bytes = Files.readAllBytes(file);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static Map<String, String> decode(String value) {
        Map<String, String> form = new HashMap<>();
        if (value == null || value.isBlank()) return form;
        for (String pair : value.split("&")) {
            String[] parts = pair.split("=", 2);
            form.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
                    parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "");
        }
        return form;
    }

    private static String token(HttpExchange exchange) throws ErroJogo {
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        Sala.require(authorization != null && authorization.startsWith("Bearer "), "Informe a sessão.");
        return authorization.substring(7);
    }

    private static void respond(HttpExchange exchange, int status, Object value) throws IOException {
        byte[] bytes = ConversorJson.write(value).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override
    public void close() {
        http.stop(0);
        workers.shutdownNow();
        for (Feed feed : feeds) {
            try {
                UnicastRemoteObject.unexportObject(feed, true);
            } catch (java.rmi.NoSuchObjectException ignored) {}
        }
    }
}
