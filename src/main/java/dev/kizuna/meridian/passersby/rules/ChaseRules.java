package dev.kizuna.meridian.passersby.rules;

/** 追杀这一场谁有理，玩家做了什么记多少品德。 */
public final class ChaseRules {
    /** 玩家在这一场里做的事。 */
    public enum Act {
        /** 打退追的人。 */
        DROVE_OFF("drove_off", 8, -6),
        /** 帮着拿住逃的人。 */
        HANDED_OVER("handed_over", -8, 6),
        /** 指错路把追的人引开。 */
        MISLED("misled", 4, -3),
        /** 等两边打完抢东西。 */
        LOOTED("looted", -10, -6);

        private final String key;
        private final int innocent;
        private final int guilty;

        Act(String key, int innocent, int guilty) {
            this.key = key;
            this.innocent = innocent;
            this.guilty = guilty;
        }

        public String key() {
            return key;
        }

        /** 逃的人有理或理亏时，这件事记几分。 */
        public int delta(boolean fugitiveInnocent) {
            return fugitiveInnocent ? innocent : guilty;
        }
    }

    private ChaseRules() { }

    /** 逃的人有没有理，开场抽一次，这一场里不再变；roll 在 0–1 之间。 */
    public static boolean innocent(PasserSettings settings, double roll) {
        return roll < settings.innocentShare();
    }
}
