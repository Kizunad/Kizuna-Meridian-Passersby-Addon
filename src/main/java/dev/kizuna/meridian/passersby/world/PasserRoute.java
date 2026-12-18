package dev.kizuna.meridian.passersby.world;

import dev.kizuna.meridian.humanoid.fabric.HumanoidTravels;
import dev.kizuna.meridian.passersby.rules.PasserRules.Way;
import dev.kizuna.meridian.roads.api.RoadLines;
import dev.kizuna.meridian.roads.plan.RoadKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;

/**
 * 一趟路从哪到哪。
 *
 * @param points 依次经过的地方
 * @param start 从第几个点现身；这一点此刻没有玩家看得见
 */
public record PasserRoute(Way way, List<BlockPos> points, int start) {
    /** 路离玩家这么近才算「从他身边过」。 */
    private static final double ROAD_RADIUS = 40;
    /** 沿路往两头各取多远。 */
    private static final double REACH = 112;
    /** 路点约两格一个，隔几个取一个。 */
    private static final int THIN = 4;
    /** 野地里从玩家身旁多远处擦过。 */
    private static final int ASIDE_MIN = 6;
    private static final int ASIDE_SPAN = 7;
    private static final int WILD_HALF = 88;
    private static final int WILD_STEP = 8;
    /** 野地里试几个方向：从身后起，两边来回偏。 */
    private static final int WILD_TRIES = 6;
    private static final double WILD_TURN = Math.toRadians(25);

    public PasserRoute {
        points = List.copyOf(points);
    }

    /** 玩家附近有没有路，是什么路。 */
    public static Way way(ServerPlayer player) {
        return RoadLines.nearest(player.level(), player.blockPosition(), ROAD_RADIUS, REACH)
                .map(stretch -> way(stretch.kind())).orElse(Way.WILD);
    }

    /** 给这名玩家身边安排一趟路；路的两头和野地都没有看不见的现身处时为空。 */
    public static Optional<PasserRoute> plan(ServerPlayer player, RandomSource random) {
        ServerLevel level = player.level();
        var stretch = RoadLines.nearest(level, player.blockPosition(), ROAD_RADIUS, REACH);
        if (stretch.isEmpty()) {
            return wild(player, random);
        }
        List<BlockPos> points = new ArrayList<>();
        List<int[]> line = stretch.get().points();
        for (int i = 0; i < line.size(); i += THIN) {
            points.add(new BlockPos(line.get(i)[0], 0, line.get(i)[1]));
        }
        // 先随便挑一头来，那头没有看不见的地方就换另一头。
        if (random.nextBoolean()) {
            Collections.reverse(points);
        }
        Way way = way(stretch.get().kind());
        Optional<PasserRoute> route = from(level, player, way, points);
        if (route.isPresent()) {
            return route;
        }
        Collections.reverse(points);
        return from(level, player, way, points);
    }

    private static Way way(RoadKind kind) {
        return kind == RoadKind.TRUNK ? Way.HIGHWAY : Way.FOOTPATH;
    }

    private static Optional<PasserRoute> wild(ServerPlayer player, RandomSource random) {
        double behind = Math.toRadians(player.getYRot());
        int aside = (ASIDE_MIN + random.nextInt(ASIDE_SPAN)) * (random.nextBoolean() ? 1 : -1);
        for (int i = 0; i < WILD_TRIES; i++) {
            double turn = WILD_TURN * ((i + 1) / 2) * (i % 2 == 0 ? 1 : -1);
            double heading = behind + turn;
            // 朝向 heading 走：原版里偏航 0 朝南（+z），往左转为正。
            double dx = -Math.sin(heading);
            double dz = Math.cos(heading);
            List<BlockPos> points = new ArrayList<>();
            for (int along = -WILD_HALF; along <= WILD_HALF; along += WILD_STEP) {
                points.add(BlockPos.containing(player.getX() + dx * along - dz * aside, 0,
                        player.getZ() + dz * along + dx * aside));
            }
            Optional<PasserRoute> route = from(player.level(), player, Way.WILD, points);
            if (route.isPresent()) {
                return route;
            }
        }
        return Optional.empty();
    }

    /** 现身处必须在玩家的前半程，不然人一露面就是往远处走，等于没来。 */
    private static Optional<PasserRoute> from(ServerLevel level, ServerPlayer player, Way way, List<BlockPos> points) {
        if (points.size() < 2) {
            return Optional.empty();
        }
        int closest = 0;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < points.size(); i++) {
            double dx = points.get(i).getX() - player.getX();
            double dz = points.get(i).getZ() - player.getZ();
            if (dx * dx + dz * dz < best) {
                best = dx * dx + dz * dz;
                closest = i;
            }
        }
        int passing = closest;
        return HumanoidTravels.start(level, points).filter(start -> start < passing)
                .map(start -> new PasserRoute(way, points, start));
    }
}
