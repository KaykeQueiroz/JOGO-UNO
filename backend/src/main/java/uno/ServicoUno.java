package uno;

import java.rmi.Remote;
import java.rmi.RemoteException;

/**
 * contrato remoto do jogo: lista tudo o que um cliente pode pedir ao servidor via rmi.
 * toda chamada pode lançar RemoteException (falha de rede) ou ErroJogo (erro de regra).
 */

public interface ServicoUno extends Remote {

    // cria uma sala nova e devolve a sessão de quem a criou
    DadosJogo.Session create(String name, int capacity) throws RemoteException, ErroJogo;

    // entra em uma sala existente usando o código dela
    DadosJogo.Session join(String room, String name) throws RemoteException, ErroJogo;

    // consulta o estado atual da partida para o dono do token
    DadosJogo.State state(String token) throws RemoteException, ErroJogo;

    // sai da sala e libera a vaga; o primeiro jogador restante assume a administração
    void leave(String token) throws RemoteException, ErroJogo;

    // executa uma ação (iniciar, encerrar, jogar, comprar, passar ou declarar uno)
    DadosJogo.State execute(DadosJogo.Command command) throws RemoteException, ErroJogo;

    // registra um ouvinte para receber as atualizações da partida
    void subscribe(String token, OuvinteJogo callback) throws RemoteException, ErroJogo;

    // remove o ouvinte registrado
    void unsubscribe(String token, OuvinteJogo callback) throws RemoteException;
}
