package dev.kizuna.meridian.passersby.rules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 收旧货的怎么估价、几件换一卷。纯函数，价钱是铜钱文数。 */
public final class ScrapRules {
    /** 一卷功法抵得上这么多文的旧货。 */
    public static final long SCROLL_WORTH = 90;
    /** 快坏的东西只剩几成价。 */
    private static final double WORN_SHARE = 0.4;

    /** 旧货分四档，每档收哪些东西写在物品标签 {@code meridian_passersby:scrap/<档>} 里。 */
    public enum Grade {
        POOR("poor", 3), PLAIN("plain", 10), GOOD("good", 40), FINE("fine", 160);

        private final String key;
        private final long copper;

        Grade(String key, long copper) {
            this.key = key;
            this.copper = copper;
        }

        public String key() {
            return key;
        }
    }

    private ScrapRules() { }

    /** 一件值几文：按档和磨损；left 是剩下的耐久比例，不会坏的东西写 1。至少一文。 */
    public static long worth(Grade grade, double left) {
        return Math.max(1, Math.round(grade.copper * (WORN_SHARE + (1 - WORN_SHARE) * left)));
    }

    /**
     * 凑一卷要拿哪几件：先拿值钱的，凑够了再把用不着的便宜货退回去。
     *
     * @param worths 包里每件值几文
     * @return 拿第几件，照原来的次序；全拿上也不够时为空表
     */
    public static List<Integer> barter(List<Long> worths, long need) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < worths.size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.comparingLong(worths::get).reversed());
        List<Integer> taken = new ArrayList<>();
        long sum = 0;
        for (int i : order) {
            if (sum >= need) {
                break;
            }
            taken.add(i);
            sum += worths.get(i);
        }
        if (sum < need) {
            return List.of();
        }
        for (int i : List.copyOf(taken).reversed()) {
            if (sum - worths.get(i) >= need) {
                taken.remove(Integer.valueOf(i));
                sum -= worths.get(i);
            }
        }
        taken.sort(null);
        return List.copyOf(taken);
    }
}
