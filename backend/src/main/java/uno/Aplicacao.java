package uno;

import java.io.ObjectInputFilter;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.rmi.NoSuchObjectException;
import java.rmi.Remote;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.concurrent.CountDownLatch;

/**
 * ponto de partida do programa. conforme a propriedade uno.mode, sobe:
 * all    = servidor do jogo (rmi) e ponte http juntos, que é o modo normal
 * server = somente o servidor do jogo
 * bridge = somente a ponte http, conectando-se a um servidor que já esteja rodando
 */

public final class Aplicacao {

    public static void main(String[] args) throws Exception {

        // configurações lidas das propriedades -D da linha de comando (com valores padrão)
        String mode = System.getProperty("uno.mode", "all");
        String rmiHost = System.getProperty("uno.rmiHost", "127.0.0.1");
        String httpHost = System.getProperty("uno.httpHost", "127.0.0.1");

        int registryPort = Integer.getInteger("uno.registryPort", 1099);
        int gamePort = Integer.getInteger("uno.gamePort", 1100);
        int httpPort = Integer.getInteger("uno.httpPort", 8080);

        // endereço que os clientes usarão para chamar de volta o servidor (callbacks)
        System.setProperty("java.rmi.server.hostname", System.getProperty("uno.callbackHost", rmiHost));

        // tempo máximo de espera (5 segundos) para respostas e conexões rmi
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", "5000");
        System.setProperty("sun.rmi.transport.connectionTimeout", "5000");

        // só tipos do contrato e coleções usadas pelos dtos são aceitos no rmi
        ObjectInputFilter.Config.setSerialFilter(serializationFilter());

        // confere se o modo informado é um dos três permitidos
        boolean isAll = mode.equals("all");
        boolean isServer = mode.equals("server");
        boolean isBridge = mode.equals("bridge");

        if (!isAll && !isServer && !isBridge) {
            throw new IllegalArgumentException("uno.mode deve ser all, server ou bridge.");
        }

        Registry registry = null;
        ServidorUno game = null;
        ServidorHttp bridge = null;

        try {

            // parte do servidor: cria o registro rmi e publica o jogo com o nome "JogoUno"
            if (!isBridge) {
                game = new ServidorUno(gamePort);
                registry = LocateRegistry.createRegistry(registryPort);
                registry.rebind("JogoUno", game);
                //System.out.println("JogoUno registrado na porta " + registryPort + ".");
            }

            // parte da ponte: encontra o jogo pelo registro rmi e abre o servidor http
            if (!isServer) {
                Registry remoteRegistry = LocateRegistry.getRegistry(rmiHost, registryPort);
                ServicoUno remoteGame = (ServicoUno) remoteRegistry.lookup("JogoUno");

                Path frontendFolder = Path.of(System.getProperty("uno.frontend", "frontend"));
                bridge = new ServidorHttp(remoteGame, httpHost, httpPort, frontendFolder);
                bridge.start();

                System.out.println("Abra http://localhost:" + httpPort + " no navegador.");
                //System.out.println("Para jogar em rede, use -Duno.httpHost=0.0.0.0.");
            }

        } catch (Exception e) {

            // se algo falhou na inicialização, desfaz o que já foi criado antes de repassar o erro
            if (bridge != null) {
                bridge.close();
            }
            if (game != null) {
                game.close();
            }
            if (registry != null) {
                UnicastRemoteObject.unexportObject(registry, true);
            }
            throw e;
        }

        // cópias "finais" das variáveis, pois a função do encerramento só pode usar variáveis que não mudam
        ServidorHttp finalBridge = bridge;
        ServidorUno finalGame = game;

        Registry finalRegistry = registry;

        // quando o programa for encerrado (ctrl+c, por exemplo), fecha tudo com cuidado
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (finalBridge != null) {
                finalBridge.close();
            }
            if (finalGame != null) {
                finalGame.close();
            }

            if (finalRegistry != null) {
                try {
                    UnicastRemoteObject.unexportObject(finalRegistry, true);
                } catch (NoSuchObjectException ignored) {
                    // o registro já tinha sido desativado
                }
            }
        }));

        // deixa o programa rodando para sempre, esperando o encerramento
        new CountDownLatch(1).await();
    }

    /**
     * monta o filtro de segurança aplicado a tudo que chega por rmi.
     * ele combina dois filtros: limites de tamanho e uma lista de tipos permitidos.
     */
    static ObjectInputFilter serializationFilter() {

        // limites contra ataques: profundidade, quantidade de referências e tamanho total em bytes
        ObjectInputFilter limits = ObjectInputFilter.Config.createFilter(
                "maxdepth=20;maxrefs=10000;maxbytes=1048576");

        // classes aceitas: as do pacote uno, as de java.base e java.rmi, e todo o resto é recusado (!*)
        ObjectInputFilter types = ObjectInputFilter.Config.createFilter(
                "uno.**;java.base/*;java.rmi/*;!*");

        // filtro que trata os stubs (proxies) do rmi à parte e delega o resto à lista de tipos
        ObjectInputFilter contracts = info -> {
            Class<?> type = info.serialClass();

            boolean isProxy = (type != null) && Proxy.isProxyClass(type);

            if (isProxy) {

                // um proxy só é aceito se implementar apenas as interfaces do nosso contrato
                if (implementsOnlyOurContracts(type)) {
                    return ObjectInputFilter.Status.ALLOWED;
                }

                return ObjectInputFilter.Status.REJECTED;
            }

            return types.checkInput(info);
        };

        // o objeto só é aceito se passar pelos dois filtros
        return ObjectInputFilter.merge(limits, contracts);
    }

    // diz se todas as interfaces do proxy são interfaces do contrato do jogo
    private static boolean implementsOnlyOurContracts(Class<?> proxyType) {
        for (Class<?> contract : proxyType.getInterfaces()) {

            boolean isGameService = (contract == ServicoUno.class);
            boolean isListener = (contract == OuvinteJogo.class);
            boolean isRemote = (contract == Remote.class);

            if (!isGameService && !isListener && !isRemote) {
                return false;
            }
        }
        
        return true;
    }
}
