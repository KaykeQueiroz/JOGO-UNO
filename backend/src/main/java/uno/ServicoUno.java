package uno;

import java.rmi.Remote;
import java.rmi.RemoteException;

public interface ServicoUno extends Remote {
    DadosJogo.Session create(String name, int capacity) throws RemoteException, ErroJogo;
    DadosJogo.Session join(String room, String name) throws RemoteException, ErroJogo;
    DadosJogo.State state(String token) throws RemoteException, ErroJogo;
    DadosJogo.State execute(DadosJogo.Command command) throws RemoteException, ErroJogo;
    void subscribe(String token, OuvinteJogo callback) throws RemoteException, ErroJogo;
    void unsubscribe(String token, OuvinteJogo callback) throws RemoteException;
}
