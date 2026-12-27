package dev.kizuna.meridian.passersby.rules;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/** 多久过来一拨、过来的是哪种人。纯函数，时间一律是玩家自己的在线刻。 */
public final class PasserRules {
    /** 一个在线日。 */
    public static final long DAY = 24_000;
    private static final long CLOCK_DAY = 24_000;
    private static final long DUSK = 12_000;
    private static final long NIGHT = 13_500;
    private static final long DAWN = 23_000;
    /** 黄昏后闲人和买卖剩几成。 */
    private static final double DUSK_SHARE = 0.4;
    private static final double TRADE_ON_HIGHWAY = 1.4;
    /** 镖队牵着牲口，走官道，少走小路，不穿野地。 */
    private static final double CONVOY_ON_FOOTPATH = 0.4;
    private static final double DANGER_ON_HIGHWAY = 0.5;
    private static final double DANGER_ON_FOOTPATH = 1.5;
    private static final double QUIET_ROAD = 1.5;

    /** 从世界时辰看出来的三段。 */
    public enum Hour { DAY, DUSK, NIGHT }

    /** 走的是什么路。 */
    public enum Way {
        /** 官道。 */
        HIGHWAY,
        /** 小路。 */
        FOOTPATH,
        /** 附近没有路，从野地里斜穿。 */
        WILD
    }

    private PasserRules() { }

    public static Hour hour(long clock) {
        long time = Math.floorMod(clock, CLOCK_DAY);
        if (time >= NIGHT && time < DAWN) {
            return Hour.NIGHT;
        }
        return time >= DUSK && time < NIGHT ? Hour.DUSK : Hour.DAY;
    }

    /** 下一拨在几刻以后；roll 在 0–1 之间。走野地的间隔加倍。 */
    public static long gap(PasserSettings settings, Way way, double roll) {
        double days = settings.gapMinDays() + roll * (settings.gapMaxDays() - settings.gapMinDays());
        return Math.round(days * DAY * (way == Way.WILD ? 2 : 1));
    }

    /**
     * 这时候能不能出危险的：进世界满了保护期，离上一次危险够久。
     *
     * @param online 玩家至今的在线刻
     * @param lastDanger 上一次危险在哪一刻，没有过为空
     */
    public static boolean dangerAllowed(PasserSettings settings, long online, Optional<Long> lastDanger) {
        if (online < settings.newcomerDays() * DAY) {
            return false;
        }
        return lastDanger.isEmpty() || online - lastDanger.get() >= settings.dangerGapDays() * DAY;
    }

    /** 各种人此时此地的比重；一种都没有时为空表。 */
    public static Map<PasserKind, Double> weights(PasserSettings settings, Hour hour, Way way, boolean danger) {
        Map<PasserKind, Double> weights = new EnumMap<>(PasserKind.class);
        for (PasserKind kind : PasserKind.values()) {
            double weight = settings.weight(kind) * byHour(kind, hour) * byWay(kind, way);
            if (weight > 0 && (danger || !kind.dangerous())) {
                weights.put(kind, weight);
            }
        }
        return weights;
    }

    /** 头目死了、路上清静的那几日：没有劫道的，闲人和镖队多起来。 */
    public static Map<PasserKind, Double> quietened(Map<PasserKind, Double> weights) {
        Map<PasserKind, Double> quiet = new EnumMap<>(PasserKind.class);
        weights.forEach((kind, weight) -> {
            if (kind != PasserKind.ROBBERS) {
                quiet.put(kind, kind == PasserKind.STROLLER || kind == PasserKind.CONVOY ? weight * QUIET_ROAD : weight);
            }
        });
        return quiet;
    }

    /** 按比重抽一种，roll 在 0–1 之间；没有可出的为空。 */
    public static Optional<PasserKind> draw(Map<PasserKind, Double> weights, double roll) {
        double left = roll * weights.values().stream().mapToDouble(Double::doubleValue).sum();
        PasserKind last = null;
        for (Map.Entry<PasserKind, Double> entry : weights.entrySet()) {
            last = entry.getKey();
            left -= entry.getValue();
            if (left < 0) {
                return Optional.of(last);
            }
        }
        return Optional.ofNullable(last);
    }

    private static double byHour(PasserKind kind, Hour hour) {
        // 夜里只剩逃的、追的和劫道的；黄昏后闲人和买卖少，带伤的照样赶路。
        if (kind.dangerous()) {
            return 1;
        }
        return switch (hour) {
            case DAY -> 1;
            case DUSK -> kind == PasserKind.WOUNDED ? 1 : DUSK_SHARE;
            case NIGHT -> 0;
        };
    }

    private static double byWay(PasserKind kind, Way way) {
        // 官道上买卖多、劫道的少，小路上反过来。
        if (kind == PasserKind.SCRAP_BUYER) {
            return way == Way.HIGHWAY ? TRADE_ON_HIGHWAY : 1;
        }
        if (kind == PasserKind.CONVOY) {
            return switch (way) {
                case HIGHWAY -> TRADE_ON_HIGHWAY;
                case FOOTPATH -> CONVOY_ON_FOOTPATH;
                case WILD -> 0;
            };
        }
        if (kind != PasserKind.ROBBERS) {
            return 1;
        }
        return switch (way) {
            case HIGHWAY -> DANGER_ON_HIGHWAY;
            case FOOTPATH -> DANGER_ON_FOOTPATH;
            case WILD -> 1;
        };
    }
}
