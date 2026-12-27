package dev.kizuna.meridian.passersby.rules;

import java.util.Arrays;
import java.util.Optional;

/** 路上会过来哪几种人。 */
public enum PasserKind {
    /** 樵夫、书生这样的闲人，走过去而已。 */
    STROLLER("stroller", Mood.IDLE, 1),
    /** 挑担收旧兵器旧衣甲的。 */
    SCRAP_BUYER("scrap_buyer", Mood.TRADE, 1),
    /** 走官道的镖队：两名镖师护着一位牵骡子的商人。 */
    CONVOY("convoy", Mood.TRADE, 4),
    /** 带伤往附近聚落走的。 */
    WOUNDED("wounded", Mood.FORTUNE, 1),
    /** 拦路杀人劫财的散匪，一个头目两个喽啰。 */
    ROBBERS("robbers", Mood.DANGER, 3),
    /** 一个逃的，两个追的。 */
    CHASE("chase", Mood.DANGER, 3);

    /** 这一拨人的性质，定比重、歇期和时辰。 */
    public enum Mood { IDLE, TRADE, FORTUNE, DANGER }

    private final String key;
    private final Mood mood;
    private final int bodies;

    PasserKind(String key, Mood mood, int bodies) {
        this.key = key;
        this.mood = mood;
        this.bodies = bodies;
    }

    /** 配置、指令、语言键里的名字。 */
    public String key() {
        return key;
    }

    public Mood mood() {
        return mood;
    }

    /** 一拨有几个身体。 */
    public int bodies() {
        return bodies;
    }

    public boolean dangerous() {
        return mood == Mood.DANGER;
    }

    public static Optional<PasserKind> of(String key) {
        return Arrays.stream(values()).filter(kind -> kind.key.equals(key)).findFirst();
    }
}
