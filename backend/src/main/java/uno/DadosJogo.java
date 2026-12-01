package uno;

import java.io.Serializable;
import java.util.List;

/**
 * objetos simples usados para trocar informações entre o servidor, a ponte http e o navegador.
 * 
 * todos são records serializáveis, então podem viajar pelo rmi e também virar json.
 * atenção: os nomes dos campos aparecem no json que o navegador recebe, então não devem ser renomeados.
 */

public final class DadosJogo {

    // esta classe serve apenas como "pasta" para os records, por isso ninguém precisa criá-la
    private DadosJogo() {}

    // uma carta do baralho
    public record Card(
            String id,      // identificador único da carta
            String color,   // red, yellow, green, blue ou wild (curinga)
            String value    // 0 a 9, skip, reverse, +2, wild ou +4
    ) implements Serializable {}

    // o que todos os jogadores podem ver de um participante (nunca inclui as cartas dele)
    public record PlayerView(
            String id,      // identificador público do jogador
            String name,    // nome exibido na mesa
            int count       // quantidade de cartas na mão
    ) implements Serializable {}

    // dados devolvidos ao criar ou entrar em uma sala
    public record Session(
            String token,       // "senha" da sessão, usada em todas as ações seguintes
            String room,        // código da sala
            String playerId     // identificador público do jogador
    ) implements Serializable {}

    // retrato completo da partida do ponto de vista de um jogador
    public record State(
            String room,                // código da sala
            String phase,               // WAITING, PLAYING ou FINISHED
            long version,               // aumenta a cada mudança, serve para detectar telas desatualizadas
            String ownerId,             // id de quem criou a sala (único que pode iniciar)
            List<PlayerView> players,   // todos os jogadores, na ordem da mesa
            List<Card> hand,            // cartas do dono da sessão (as dos outros ficam ocultas)
            Card top,                   // carta no topo do descarte
            String color,               // cor ativa (importante depois de um curinga)
            String turnId,              // id de quem joga agora (null fora da partida)
            int direction,              // 1 = sentido normal, -1 = invertido
            int deckCount,              // quantas cartas restam no monte
            String winnerId,            // id do vencedor (null enquanto ninguém venceu)
            String drawnCardId,         // carta recém-comprada que ainda pode ser jogada
            boolean uno,                // true se o jogador já declarou uno
            List<String> playableIds,   // ids das cartas que o jogador pode jogar agora
            boolean canDraw,            // true se o jogador pode comprar
            boolean canPass,            // true se o jogador pode passar a vez
            List<String> history        // últimas mensagens do jogo, da mais nova para a mais antiga
    ) implements Serializable {}

    // pedido de ação enviado por um jogador
    public record Command(
            String token,       // sessão de quem está pedindo
            String requestId,   // identificador único do pedido, evita executar a mesma jogada duas vezes
            long version,       // versão da partida que o jogador estava vendo
            String action,      // start, end, play, draw, pass ou uno
            String cardId,      // carta escolhida (somente na ação play)
            String color        // cor escolhida (somente ao jogar um curinga)
    ) implements Serializable {}
}
