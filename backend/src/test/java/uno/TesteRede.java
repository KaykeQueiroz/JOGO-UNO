package uno;

import java.net.*;
import java.net.http.*;
import java.nio.file.Path;
import java.rmi.registry.*;
import java.rmi.server.UnicastRemoteObject;
import java.util.UUID;
import java.util.concurrent.*;
import static uno.DadosJogo.*;

/**
 * teste de integração: sobe registry rmi, servidor, ponte http e um cliente http
 * em portas livres da própria máquina e percorre o caminho completo do jogo.
 *
 * 1) rmi: cria sala, entra, recebe callback, inicia e confere as 7 cartas de cada jogador
 * 2) http: cria sala e entra pela api, convidado não consegue iniciar, criador consegue
 *    e o token do convidado não aparece na resposta do criador
 * 
 * 3) arquivos e estado: a página principal é servida e /api/state responde com a sala
 * 4) sse: abre a conexão de eventos, faz uma jogada pela api e espera chegar o evento
 *    da versão seguinte (jogada, servidor, callback rmi e sse)
 *
 * no final cancela a inscrição e desativa os objetos remotos.
 */

public final class TesteRede {

    // ouvinte rmi de teste: apenas avisa quando recebeu uma atualização
    private static final class Callback extends UnicastRemoteObject implements OuvinteJogo {
        final CountDownLatch received = new CountDownLatch(1);

        Callback() throws java.rmi.RemoteException {
            super(0);
        }

        public void updated(State state) {
            received.countDown();
        }
    }

    public static void main(String[] args) throws Exception {

        // configura o rmi para usar só a própria máquina e aplica o mesmo filtro de segurança da aplicação
        System.setProperty("java.rmi.server.hostname", "127.0.0.1");
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", "5000");
        java.io.ObjectInputFilter.Config.setSerialFilter(Aplicacao.serializationFilter());

        // escolhe portas livres e sobe o registry rmi
        int registryPort = freePort();
        int httpPort = freePort();
        Registry registry = LocateRegistry.createRegistry(registryPort);

        try (ServidorUno server = new ServidorUno(0)) {
            // publica o servidor e o consulta pelo registry, como a ponte http faz na aplicação
            registry.rebind("JogoUno", server);
            ServicoUno remote = (ServicoUno) LocateRegistry.getRegistry("127.0.0.1", registryPort).lookup("JogoUno");
            Session first = remote.create("Kayke", 2);
            Session second = remote.join(first.room(), "Alana");
            // parte 1: rmi e callback (criar, entrar, receber atualização e iniciar a partida)
            Callback callback = new Callback();

            try {
                remote.subscribe(first.token(), callback);
                require(callback.received.await(5, TimeUnit.SECONDS), "Callback RMI não recebido.");

                State before = remote.state(first.token());
                State playing = remote.execute(new Command(first.token(), UUID.randomUUID().toString(),
                        before.version(), "start", null, null));

                require(playing.hand().size() == 7 && remote.state(second.token()).hand().size() == 7,
                        "Distribuição por RMI falhou.");
                        
                // parte 2: sobe a ponte http e usa a api do mesmo jeito que o navegador usaria
                try (ServidorHttp bridge = new ServidorHttp(remote, "127.0.0.1", httpPort, Path.of("frontend"))) {
                    bridge.start();
                    HttpClient client = HttpClient.newBuilder()
                            .connectTimeout(java.time.Duration.ofSeconds(5)).build();
                    String root = "http://127.0.0.1:" + httpPort;
                    // cria uma sala e entra nela pela api http
                    HttpResponse<String> created = post(client, root + "/api/rooms",
                            "name=Jogador+Teste&capacity=2", null);
                    require(created.statusCode() == 200, "Criação de sala por HTTP falhou.");
                    String room = field(created.body(), "room");
                    String ownerToken = field(created.body(), "token");
                    HttpResponse<String> joined = post(client, root + "/api/join",
                            "name=Convidado&room=" + room, null);
                    require(joined.statusCode() == 200, "Entrada na sala por HTTP falhou.");
                    String guestToken = field(joined.body(), "token");
                    // o convidado não pode iniciar, o criador pode, e o token do convidado não pode vazar
                    State waiting = remote.state(ownerToken);
                    HttpResponse<String> denied = post(client, root + "/api/actions",
                            "requestId=" + UUID.randomUUID() + "&version=" + waiting.version()
                                    + "&action=start", guestToken);
                    require(denied.statusCode() == 400, "Convidado conseguiu iniciar a partida.");
                    HttpResponse<String> started = post(client, root + "/api/actions",
                            "requestId=" + UUID.randomUUID() + "&version=" + waiting.version()
                                    + "&action=start", ownerToken);
                    require(started.statusCode() == 200, "Início da partida por HTTP falhou.");
                    require(remote.state(ownerToken).hand().size() == 7
                                    && remote.state(guestToken).hand().size() == 7,
                            "Distribuição após início por HTTP falhou.");
                    require(!started.body().contains(guestToken), "Token do convidado exposto.");
                    long menuVersion = remote.state(ownerToken).version();
                    HttpResponse<String> endDenied = post(client, root + "/api/actions",
                            "requestId=" + UUID.randomUUID() + "&version=" + menuVersion + "&action=end", guestToken);
                    require(endDenied.statusCode() == 400, "Convidado conseguiu encerrar por HTTP.");
                    HttpResponse<String> ended = post(client, root + "/api/actions",
                            "requestId=" + UUID.randomUUID() + "&version=" + menuVersion + "&action=end", ownerToken);
                    require(ended.statusCode() == 200 && remote.state(ownerToken).winnerId() == null
                            && remote.state(ownerToken).phase().equals(Sala.FINISHED), "Encerramento HTTP falhou.");
                    require(remote.state(guestToken).phase().equals(Sala.FINISHED),
                            "Encerramento não chegou ao estado do convidado.");
                    HttpResponse<String> health = client.send(HttpRequest.newBuilder(URI.create(root + "/api/health"))
                            .build(), HttpResponse.BodyHandlers.ofString());
                    require(health.statusCode() == 200, "Encerrar a partida derrubou o servidor.");
                    HttpResponse<String> restarted = post(client, root + "/api/actions",
                            "requestId=" + UUID.randomUUID() + "&version=" + remote.state(ownerToken).version()
                                    + "&action=start", ownerToken);
                    require(restarted.statusCode() == 200 && remote.state(guestToken).hand().size() == 7,
                            "Revanche por HTTP falhou.");
                    HttpResponse<String> left = post(client, root + "/api/leave", "", ownerToken);
                    require(left.statusCode() == 200 && remote.state(guestToken).ownerId()
                            .equals(remote.state(guestToken).players().get(0).id())
                            && remote.state(guestToken).phase().equals(Sala.WAITING), "Saída HTTP falhou.");
                    require(post(client, root + "/api/leave", "", ownerToken).statusCode() == 200,
                            "Repetir saída HTTP falhou.");
                    HttpResponse<String> expired = client.send(HttpRequest.newBuilder(URI.create(root + "/api/state"))
                            .header("Authorization", "Bearer " + ownerToken).build(), HttpResponse.BodyHandlers.ofString());
                    require(expired.statusCode() == 401, "Sessão removida precisa pedir nova entrada.");
                    // parte 3: a página principal é servida e o estado é consultado pela api
                    HttpResponse<String> page = client.send(HttpRequest.newBuilder(URI.create(root)).build(),
                            HttpResponse.BodyHandlers.ofString());
                    require(page.statusCode() == 200 && page.body().contains("room-code"), "Página não servida.");
                    HttpResponse<String> state = client.send(HttpRequest.newBuilder(URI.create(root + "/api/state"))
                            .header("Authorization", "Bearer " + first.token()).build(),
                            HttpResponse.BodyHandlers.ofString());
                    require(state.statusCode() == 200 && state.body().contains(first.room()), "Estado HTTP inválido.");
                    // parte 4: abre a conexão sse (eventos em tempo real)
                    HttpResponse<java.io.InputStream> events = client.send(HttpRequest.newBuilder(
                            URI.create(root + "/api/events?token=" + first.token())).build(),
                            HttpResponse.BodyHandlers.ofInputStream());
                    require(events.statusCode() == 200, "SSE não conectado.");
                    try (java.io.BufferedReader reader = new java.io.BufferedReader(
                            new java.io.InputStreamReader(events.body(), java.nio.charset.StandardCharsets.UTF_8))) {
                        // o evento inicial tem três linhas: id, data e uma linha em branco
                        require(reader.readLine().startsWith("id: "), "Evento inicial ausente.");
                        require(reader.readLine().startsWith("data: "), "Estado inicial ausente.");
                        reader.readLine();
                        // faz uma jogada pela api: compra se precisar, senão joga a primeira carta jogável
                        String body = "requestId=" + UUID.randomUUID() + "&version=" + playing.version()
                                + (playing.canDraw() ? "&action=draw"
                                : "&action=play&color=blue&cardId=" + playing.playableIds().get(0));
                        HttpResponse<String> action = client.send(HttpRequest.newBuilder(URI.create(root + "/api/actions"))
                                .header("Authorization", "Bearer " + first.token())
                                .header("Content-Type", "application/x-www-form-urlencoded")
                                .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                                HttpResponse.BodyHandlers.ofString());
                        require(action.statusCode() == 200, "Ação HTTP recusada.");
                        // a jogada sobe a versão em 1, e o evento dessa versão deve chegar pela mesma conexão sse
                        String expectedId = "id: " + (playing.version() + 1);
                        String line;
                        boolean received = false;
                        while ((line = reader.readLine()) != null) {
                            if (line.equals(expectedId)) {
                                received = true;
                                break;
                            }
                        }
                        require(received, "Callback não chegou ao SSE.");
                    }
                }
                // limpeza: cancela a inscrição e desativa os objetos remotos
                remote.unsubscribe(first.token(), callback);
            } finally {
                UnicastRemoteObject.unexportObject(callback, true);
            }
        } finally {
            UnicastRemoteObject.unexportObject(registry, true);
        }
        System.out.println("OK - RMI, callback, HTTP e SSE.");
    }

    // descobre uma porta livre pedindo uma porta qualquer ao sistema
    private static int freePort() throws Exception {
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    // envia um post como formulário, com o token no cabeçalho quando informado
    private static HttpResponse<String> post(HttpClient client, String url, String body, String token)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url))
                .timeout(java.time.Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    // extrai um campo de texto simples de uma resposta json
    private static String field(String json, String name) {
        var match = java.util.regex.Pattern.compile("\"" + name + "\":\"([^\"]+)\"").matcher(json);
        require(match.find(), "Campo ausente na resposta: " + name);
        return match.group(1);
    }

    // lança AssertionError com a mensagem informada quando a condição é falsa
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
