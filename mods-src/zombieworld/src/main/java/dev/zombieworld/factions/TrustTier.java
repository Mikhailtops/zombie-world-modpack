package dev.zombieworld.factions;

public enum TrustTier {
    HOSTILE("Враг"),
    DISTRUST("Недоверие"),
    NEUTRAL("Нейтрал"),
    TRUSTED("Свой"),
    ALLY("Союзник");

    private final String displayName;

    TrustTier(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    public static TrustTier fromScore(int score) {
        if (score <= -50) {
            return HOSTILE;
        }
        if (score <= -10) {
            return DISTRUST;
        }
        if (score <= 29) {
            return NEUTRAL;
        }
        if (score <= 69) {
            return TRUSTED;
        }
        return ALLY;
    }
}
