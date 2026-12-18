package dev.kizuna.meridian.passersby.rules;

/** 劫道的什么样的人不敢惹、头目有多强、打到什么份上认栽。 */
public final class RobberRules {
    /** 品德低到这个份上，劫道的认得这张脸，绕着走。 */
    private static final int DREADED = -60;
    /** 对上修出真炁的人，头目自己也是真炁的机会。 */
    private static final double STRONG_CHANCE = 0.4;
    /** 头目伤到这个份上就认栽；喽啰都倒了，他撑得更短。 */
    private static final double BREAKS = 0.35;
    private static final double BREAKS_ALONE = 0.6;

    private RobberRules() { }

    public static boolean dreads(int morality) {
        return morality <= DREADED;
    }

    /** 头目是不是真炁；roll 在 0–1 之间。只有对上真炁的玩家才会。 */
    public static boolean strong(boolean playerTrueQi, double roll) {
        return playerTrueQi && roll < STRONG_CHANCE;
    }

    /** 打到这个份上头目认栽没有：health 是剩下的伤势比例，standing 是还站着的喽啰数。 */
    public static boolean broken(double health, int standing) {
        return health <= (standing == 0 ? BREAKS_ALONE : BREAKS);
    }
}
