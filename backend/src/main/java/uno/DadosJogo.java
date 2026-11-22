package uno;

import java.io.Serializable;
import java.util.List;

public final class DadosJogo {
    private DadosJogo() {}

    public record Card(String id, String color, String value) implements Serializable {}
    public record PlayerView(String id, String name, int count) implements Serializable {}
    public record Session(String token, String room, String playerId) implements Serializable {}
    public record State(
            String room, String phase, long version, String ownerId,
            List<PlayerView> players, List<Card> hand, Card top,
            String color, String turnId, int direction, int deckCount,
            String winnerId, String drawnCardId, boolean uno,
            List<String> playableIds, boolean canDraw, boolean canPass,
            List<String> history
    ) implements Serializable {}

    public record Command(
            String token, String requestId, long version,
            String action, String cardId, String color
    ) implements Serializable {}
}
