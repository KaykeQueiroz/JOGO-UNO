package uno;

import java.rmi.Remote;
import java.rmi.RemoteException;

/**
 * contrato do "ouvinte" (callback) que o servidor chama quando a partida muda.
 * quem implementa este contrato recebe as atualizações sem precisar ficar perguntando.
 */

public interface OuvinteJogo extends Remote {

    // chamado pelo servidor sempre que o estado da sala muda
    void updated(DadosJogo.State state) throws RemoteException;
}
