package uno;

import java.rmi.Remote;
import java.rmi.RemoteException;

public interface OuvinteJogo extends Remote {
    void updated(DadosJogo.State state) throws RemoteException;
}
