package uno;

/**
 * erro de regra do jogo ou de dados inválidos, por exemplo jogar uma carta fora da vez.
 * a mensagem é escrita para o jogador e chega até a tela do navegador.
 */

public class ErroJogo extends Exception {

    public ErroJogo(String message) {
        super(message);
    }
}
