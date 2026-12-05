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

/**
 * ponte entre o navegador e o servidor rmi.
 * invoca o execute no stub RMI 
 * traduz os pedidos http para chamadas rmi e transforma os callbacks em eventos sse
 * (server-sent events), que mantêm uma conexão aberta enviando atualizações ao navegador.
 * 
 * ponte receb os callbacks e envia para o navegador via sse
 */

public final class ServidorHttp implements AutoCloseable {

    // únicos arquivos do front-end que podem ser baixados (impede acesso a outros arquivos do disco)
    private static final Set<String> ASSETS = Set.of("index.html", "style.css", "app.js", "animations.js");

    private static final int MAX_BODY_BYTES = 8192;           // tamanho máximo de um pedido POST
    private static final int MAX_STREAMS = 400;               // conexões sse abertas ao mesmo tempo
    private static final int KEEP_ALIVE_SECONDS = 15;         // intervalo entre sinais de "ainda estou aqui"
    private static final String BEARER_PREFIX = "Bearer ";

    private final ServicoUno service;       // acesso remoto ao servidor do jogo
    private final HttpServer http;
    private final Path frontend;            // pasta com os arquivos do front-end

    // cada requisição roda em uma virtual thread, o que permite muitas conexões sse abertas
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    private final Semaphore streams = new Semaphore(MAX_STREAMS);       // controla o limite de conexões sse
    private final Set<Feed> feeds = ConcurrentHashMap.newKeySet();      // ouvintes ativos (para fechar no final)

    // ouvinte rmi que guarda o estado mais recente de um navegador conectado por sse
    private static final class Feed extends UnicastRemoteObject implements OuvinteJogo {

        // fila com espaço para um único estado, o mais recente
        final ArrayBlockingQueue<State> queue = new ArrayBlockingQueue<>(1);

        Feed() throws RemoteException {
            super(0);  // porta 0 = o sistema escolhe uma porta livre
        }

        // chamado pelo servidor do jogo a cada mudança
        @Override
        public void updated(State state) {
            
            // o estado é sempre completo, então basta guardar o mais novo:
            // se o navegador for lento, o estado antigo é descartado e ele recebe só o atual
            queue.poll();
            queue.offer(state);
        }
    }

    public ServidorHttp(ServicoUno service, String host, int port, Path frontend) throws IOException {
        this.service = service;
        this.frontend = frontend.toAbsolutePath().normalize();

        http = HttpServer.create(new InetSocketAddress(host, port), 32);
        http.setExecutor(workers);

        // uma única rota "/" recebe tudo e o método handle decide o que fazer
        http.createContext("/", this::handle);
    }

    public void start() {
        http.start();
    }

    // recebe qualquer requisição e decide para onde ela vai
    private void handle(HttpExchange exchange) throws IOException {
        try {
            // proteção simples: recusa pedidos vindos de outro site (cabeçalho Origin diferente do endereço)
            String origin = exchange.getRequestHeaders().getFirst("Origin");
            String host = exchange.getRequestHeaders().getFirst("Host");

            boolean hasOrigin = (origin != null);
            if (hasOrigin) {
                String expectedOrigin = "http://" + host;

                if (!origin.equals(expectedOrigin)) {
                    respond(exchange, 403, Map.of("error", "Origem não permitida."));
                    return;
                }
            }

            String path = exchange.getRequestURI().getPath();

            // conexão de eventos em tempo real
            if (path.equals("/api/events")) {
                events(exchange);
                return;
            }

            // demais rotas da api
            if (path.startsWith("/api/")) {
                api(exchange, path);
                return;
            }

            // qualquer outro caminho é tratado como arquivo do front-end
            staticFile(exchange, path);

        } catch (ErroJogo | IllegalArgumentException e) {
            // erro de regra ou dado inválido: o problema foi do pedido (400)
            String message = e.getMessage();
            if (message == null) {
                message = "Pedido inválido.";
            }
            respond(exchange, 400, Map.of("error", message));

        } catch (RemoteException e) {
            // não foi possível falar com o servidor do jogo (503)
            System.err.println("Falha de comunicação RMI: " + e.getMessage());
            respond(exchange, 503, Map.of("error", "O servidor do jogo está indisponível."));

        } catch (Exception e) {
            // qualquer outra falha inesperada (500)
            System.err.println("Erro HTTP: " + e);
            respond(exchange, 500, Map.of("error", "Não foi possível concluir a operação."));

        } finally {
            exchange.close();
        }
    }

    // trata as rotas que começam com /api/
    private void api(HttpExchange exchange, String path) throws Exception {
        String method = exchange.getRequestMethod();

        // verificação de saúde: confirma que a ponte está no ar
        if (path.equals("/api/health") && method.equals("GET")) {
            respond(exchange, 200, Map.of("status", "ok"));
            return;
        }

        // consulta do estado atual (usa o token do cabeçalho Authorization)
        if (path.equals("/api/state") && method.equals("GET")) {
            try {
                respond(exchange, 200, service.state(token(exchange)));
            } catch (ErroJogo e) {
                respond(exchange, 401, Map.of("error", e.getMessage()));
            }
            return;
        }

        // as demais rotas aceitam somente POST
        if (!method.equals("POST")) {
            respond(exchange, 405, Map.of("error", "Método não permitido."));
            return;
        }

        // os dados do POST chegam como formulário (nome=valor&nome2=valor2)
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        boolean isForm = (contentType != null) && contentType.startsWith("application/x-www-form-urlencoded");
        Sala.require(isForm, "Envie os dados como formulário.");

        // lê um byte a mais que o limite só para saber se o pedido passou do tamanho permitido
        byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            respond(exchange, 413, Map.of("error", "Pedido muito grande."));
            return;
        }

        Map<String, String> form = decode(new String(body, StandardCharsets.UTF_8));

        // escolhe a operação de acordo com a rota (response fica null se a rota não existir)
        Object response = null;

        if (path.equals("/api/rooms")) {
            // criar sala: se a capacidade não vier no formulário, usa 4
            String name = form.get("name");
            int capacity = Integer.parseInt(form.getOrDefault("capacity", "4"));
            response = service.create(name, capacity);

        } else if (path.equals("/api/join")) {
            // entrar em uma sala existente
            String room = form.get("room");
            String name = form.get("name");
            response = service.join(room, name);

        } else if (path.equals("/api/leave")) {
            service.leave(token(exchange));
            response = Map.of("ok", true);

        } else if (path.equals("/api/actions")) {
            // jogar, comprar, passar etc.: se a versão não vier, usa -1 (que será recusada)
            String token = token(exchange);
            long version = Long.parseLong(form.getOrDefault("version", "-1"));

            Command command = new Command(token, form.get("requestId"), version,
                    form.get("action"), form.get("cardId"), form.get("color"));
            response = service.execute(command);
        }

        if (response == null) {
            respond(exchange, 404, Map.of("error", "Rota não encontrada."));
        } else {
            respond(exchange, 200, response);
        }
    }

    // mantém uma conexão sse aberta enviando as atualizações da partida ao navegador
    private void events(HttpExchange exchange) throws Exception {
        if (!exchange.getRequestMethod().equals("GET")) {
            respond(exchange, 405, Map.of("error", "Método não permitido."));
            return;
        }

        // o sse não permite cabeçalhos personalizados, por isso o token vem na url
        String token = decode(exchange.getRequestURI().getRawQuery()).get("token");

        // se o token for inválido, esta chamada lança ErroJogo e a conexão nem chega a abrir
        service.state(token);

        // recusa a conexão quando o limite de conexões abertas já foi atingido
        boolean gotSlot = streams.tryAcquire();
        if (!gotSlot) {
            respond(exchange, 503, Map.of("error", "Limite de conexões atingido."));
            return;
        }

        Feed feed = null;
        try {
            // cria o ouvinte e inscreve no servidor do jogo
            feed = new Feed();
            feeds.add(feed);
            service.subscribe(token, feed);

            // cabeçalhos próprios de uma conexão sse (tamanho 0 = resposta sem fim definido)
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.sendResponseHeaders(200, 0);

            OutputStream out = exchange.getResponseBody();

            // envia o estado atual logo de cara, caso algo tenha mudado durante a inscrição
            writeEvent(out, service.state(token));

            // repete até a conexão cair ou a thread ser interrompida
            while (!Thread.currentThread().isInterrupted()) {
                State state = feed.queue.poll(KEEP_ALIVE_SECONDS, TimeUnit.SECONDS);

                if (state == null) {
                    // nada de novo: envia um comentário sse só para manter a conexão viva
                    out.write(": keep-alive\n\n".getBytes(StandardCharsets.UTF_8));
                } else {
                    writeEvent(out, state);
                }

                out.flush();
            }

        } catch (IOException ignored) {
            // o navegador fechou a conexão, e o EventSource reconecta sozinho quando a rede voltar

        } catch (InterruptedException e) {
            // restaura a marca de interrupção para quem estiver acima poder reagir
            Thread.currentThread().interrupt();

        } finally {
            // limpeza: cancela a inscrição, remove o ouvinte e libera a vaga da conexão
            if (feed != null) {
                try {
                    service.unsubscribe(token, feed);
                } catch (RemoteException ignored) {
                    // se o servidor já caiu, não há o que cancelar
                }

                feeds.remove(feed);

                try {
                    UnicastRemoteObject.unexportObject(feed, true);
                } catch (java.rmi.NoSuchObjectException ignored) {
                    // o objeto já tinha sido desativado
                }
            }
            streams.release();
        }
    }

    // escreve um evento sse: "id" é a versão do estado e "data" é o estado em json
    private static void writeEvent(OutputStream out, State state) throws IOException {
        String event = "id: " + state.version() + "\n"
                + "data: " + ConversorJson.write(state) + "\n\n";

        out.write(event.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    // entrega um arquivo do front-end (html, css ou javascript)
    private void staticFile(HttpExchange exchange, String path) throws IOException {
        if (!exchange.getRequestMethod().equals("GET")) {
            respond(exchange, 405, Map.of("error", "Método não permitido."));
            return;
        }

        // a raiz "/" entrega a página principal, os outros caminhos perdem a barra inicial
        String name;
        if (path.equals("/")) {
            name = "index.html";
        } else {
            name = path.substring(1);
        }

        // só entrega arquivos da lista permitida
        if (!ASSETS.contains(name)) {
            respond(exchange, 404, Map.of("error", "Arquivo não encontrado."));
            return;
        }

        Path file = frontend.resolve(name);
        if (!Files.isRegularFile(file)) {
            respond(exchange, 404, Map.of("error", "Abra o servidor na pasta do projeto."));
            return;
        }

        // define o tipo do conteúdo pela extensão do arquivo
        String contentType;
        if (name.endsWith(".css")) {
            contentType = "text/css";
        } else if (name.endsWith(".js")) {
            contentType = "text/javascript";
        } else {
            contentType = "text/html";
        }

        byte[] bytes = Files.readAllBytes(file);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    // transforma "a=1&b=2" em um mapa {a: 1, b: 2}, decodificando %xx e "+"
    private static Map<String, String> decode(String value) {
        Map<String, String> form = new HashMap<>();

        if (value == null || value.isBlank()) {
            return form;
        }

        for (String pair : value.split("&")) {
            // o limite 2 garante que só o primeiro "=" separa nome e valor
            String[] parts = pair.split("=", 2);

            String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);

            String fieldValue = "";
            if (parts.length == 2) {
                fieldValue = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
            }

            form.put(key, fieldValue);
        }

        return form;
    }

    // extrai o token do cabeçalho "Authorization: Bearer <token>"
    private static String token(HttpExchange exchange) throws ErroJogo {
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");

        boolean hasBearer = (authorization != null) && authorization.startsWith(BEARER_PREFIX);
        Sala.require(hasBearer, "Informe a sessão.");

        return authorization.substring(BEARER_PREFIX.length());
    }

    // envia uma resposta em json com o código http informado
    private static void respond(HttpExchange exchange, int status, Object value) throws IOException {
        byte[] bytes = ConversorJson.write(value).getBytes(StandardCharsets.UTF_8);

        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    // para o servidor http, as threads e desativa todos os ouvintes ainda abertos
    @Override
    public void close() {
        http.stop(0);
        workers.shutdownNow();

        for (Feed feed : feeds) {
            try {
                UnicastRemoteObject.unexportObject(feed, true);
            } catch (java.rmi.NoSuchObjectException ignored) {
                // o ouvinte já tinha sido desativado
            }
        }
    }
}
