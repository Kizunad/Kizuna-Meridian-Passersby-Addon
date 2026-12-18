package dev.kizuna.meridian.passersby.rules;

import dev.kizuna.meridian.config.TomlFile;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.tomlj.TomlTable;

/**
 * config/meridian-passersby.toml：多久过来一拨、各种人的比重、危险的歇期和新人保护、人数上限、卡顿时停出。
 * 旧文件缺的键按默认补上写回；不认识的键和越界的值拒绝启动，免得写错了还以为生效。
 */
public record PasserSettings(boolean enabled, double gapMinDays, double gapMaxDays, double dangerGapDays,
                             double newcomerDays, int maxGroups, int maxBodies, double maxTickMillis,
                             double innocentShare, Map<PasserKind, Double> weights) {
    public static final String DEFAULT_RESOURCE = "/meridian-passersby.toml";
    private static final TomlFile TOML = new TomlFile("meridian-passersby.toml");
    private static final String WEIGHTS = "weights";
    private static final Set<String> KEYS = Set.of("enabled", "gap_min_days", "gap_max_days", "danger_gap_days",
            "newcomer_days", "max_groups", "max_bodies", "max_tick_millis", "innocent_share", WEIGHTS);
    private static final double MAX_DAYS = 1_000;
    private static final double MIN_GAP_DAYS = 0.05;
    private static final int MAX_COUNT = 64;
    private static final double MAX_MILLIS = 1_000;
    private static final double MAX_WEIGHT = 1_000;

    public PasserSettings {
        weights = Map.copyOf(weights);
    }

    public double weight(PasserKind kind) {
        return weights.get(kind);
    }

    public static PasserSettings load(Path path) {
        return TomlFile.load(path, PasserSettings.class, DEFAULT_RESOURCE, PasserSettings::parse);
    }

    public static PasserSettings defaults() {
        return parse(TomlFile.resource(PasserSettings.class, DEFAULT_RESOURCE));
    }

    public static PasserSettings parse(String text) {
        TomlTable root = TOML.parse(text);
        TOML.checkKeys(root, KEYS, "");
        double gapMin = number(root, "gap_min_days", "", MIN_GAP_DAYS, MAX_DAYS);
        double gapMax = number(root, "gap_max_days", "", MIN_GAP_DAYS, MAX_DAYS);
        if (gapMax < gapMin) {
            throw TOML.invalid("gap_max_days 不能小于 gap_min_days");
        }
        if (!root.isBoolean("enabled")) {
            throw TOML.invalid("enabled 要写 true 或 false");
        }
        TomlTable table = TOML.table(root, WEIGHTS, WEIGHTS);
        Set<String> kinds = new HashSet<>();
        Map<PasserKind, Double> weights = new EnumMap<>(PasserKind.class);
        for (PasserKind kind : PasserKind.values()) {
            kinds.add(kind.key());
            weights.put(kind, number(table, kind.key(), WEIGHTS + ".", 0, MAX_WEIGHT));
        }
        TOML.checkKeys(table, kinds, WEIGHTS + ".");
        return new PasserSettings(root.getBoolean("enabled"), gapMin, gapMax,
                number(root, "danger_gap_days", "", 0, MAX_DAYS), number(root, "newcomer_days", "", 0, MAX_DAYS),
                count(root, "max_groups"), count(root, "max_bodies"),
                number(root, "max_tick_millis", "", 1, MAX_MILLIS), number(root, "innocent_share", "", 0, 1), weights);
    }

    private static double number(TomlTable table, String key, String prefix, double minimum, double maximum) {
        double value = TOML.finiteNumber(table, key, prefix + key);
        if (value < minimum || value > maximum) {
            throw TOML.invalid(prefix + key + " 要在 " + minimum + " 到 " + maximum + " 之间：" + value);
        }
        return value;
    }

    private static int count(TomlTable table, String key) {
        int value = TOML.positiveInteger(table, key, key);
        if (value > MAX_COUNT) {
            throw TOML.invalid(key + " 最多 " + MAX_COUNT + "：" + value);
        }
        return value;
    }
}
