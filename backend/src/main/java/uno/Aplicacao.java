package uno;

import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.concurrent.CountDownLatch;

public final class Aplicacao {
    public static void main(String[] args) throws Exception {
        String mode = System.getProperty("uno.mode", "all");
        String rmiHost = System.getProperty("uno.rmiHost", "127.0.0.1");
        String httpHost = System.getProperty("uno.httpHost", "127.0.0.1");
        int registryPort = Integer.getInteger("uno.registryPort", 1099);
        int gamePort = Integer.getInteger("uno.gamePort", 1100);
        int httpPort = Integer.getInteger("uno.httpPort", 8080);

        System.setProperty("java.rmi.server.hostname", System.getProperty("uno.callbackHost", rmiHost));
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", "5000");
        System.setProperty("sun.rmi.transport.connectionTimeout", "5000");
        // Só tipos do contrato e coleções usadas pelos DTOs são aceitos no RMI.
        java.io.ObjectInputFilter.Config.setSerialFilter(serializationFilter());

        if (!mode.equals("all") && !mode.equals("server") && !mode.equals("bridge")) {
            throw new IllegalArgumentException("uno.mode deve ser all, server ou bridge.");
        }
        Registry registry = null;
        ServidorUno game = null;
        ServidorHttp bridge = null;
        try {
            if (!mode.equals("bridge")) {
                game = new ServidorUno(gamePort);
                registry = LocateRegistry.createRegistry(registryPort);
                registry.rebind("JogoUno", game);
                System.out.println("JogoUno registrado na porta " + registryPort + ".");
            }
            if (!mode.equals("server")) {
                Registry remoteRegistry = LocateRegistry.getRegistry(rmiHost, registryPort);
                ServicoUno remoteGame = (ServicoUno) remoteRegistry.lookup("JogoUno");
                bridge = new ServidorHttp(remoteGame, httpHost, httpPort,
                        Path.of(System.getProperty("uno.frontend", "frontend")));
                bridge.start();
                System.out.println("Abra http://localhost:" + httpPort + " no navegador.");
                System.out.println("Para jogar em rede, use -Duno.httpHost=0.0.0.0.");
            }
        } catch (Exception e) {
            if (bridge != null) bridge.close();
            if (game != null) game.close();
            if (registry != null) UnicastRemoteObject.unexportObject(registry, true);
            throw e;
        }
        ServidorHttp finalBridge = bridge;
        ServidorUno finalGame = game;
        Registry finalRegistry = registry;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (finalBridge != null) finalBridge.close();
            if (finalGame != null) finalGame.close();
            if (finalRegistry != null) {
                try {
                    UnicastRemoteObject.unexportObject(finalRegistry, true);
                } catch (java.rmi.NoSuchObjectException ignored) {}
            }
        }));
        new CountDownLatch(1).await();
    }

    static java.io.ObjectInputFilter serializationFilter() {
        var limits = java.io.ObjectInputFilter.Config.createFilter(
                "maxdepth=20;maxrefs=10000;maxbytes=1048576");
        var types = java.io.ObjectInputFilter.Config.createFilter(
                "uno.**;java.base/*;java.rmi/*;!*");
        java.io.ObjectInputFilter contracts = info -> {
            Class<?> type = info.serialClass();
            if (type != null && java.lang.reflect.Proxy.isProxyClass(type)) {
                boolean known = java.util.Arrays.stream(type.getInterfaces())
                        .allMatch(contract -> contract == ServicoUno.class || contract == OuvinteJogo.class
                                || contract == java.rmi.Remote.class);
                return known ? java.io.ObjectInputFilter.Status.ALLOWED
                        : java.io.ObjectInputFilter.Status.REJECTED;
            }
            return types.checkInput(info);
        };
        return java.io.ObjectInputFilter.merge(limits, contracts);
    }
}
