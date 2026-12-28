package dev.kizuna.meridian.passersby;

import dev.kizuna.inventoryui.client.InventoryUiClient;
import dev.kizuna.inventoryui.workspace.UiVersion;
import dev.kizuna.meridian.story.fabric.StorySkins;
import dev.kizuna.meridian.vanilla.HitLineQueue;
import dev.kizuna.meridian.vanilla.fabric.client.HitWordsHud;
import dev.kizuna.meridian.vanilla.fabric.client.HitWordsSettings;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

/**
 * 打中描述的实拍：拿刀、拿棍、拿枪、空手各打一个劫匪几下，再打一个穿铁胸甲的，最后关掉开关打、切到旧版界面打。
 * 用 {@code -PpasserTake=hit-words} 单拍。帧存到 ../hit-words-frames/&lt;段&gt;/，lines.tsv 记每一帧屏幕上有哪几行。
 */
public final class HitWordsRecording implements FabricClientGameTest {
    static final String TAKE = "hit-words";
    private static final Path FRAMES = Path.of("../hit-words-frames");
    private static final int FLOOR = 99;
    private static final int STAND = 100;
    private static final int SETTLE = 40;
    private static final int SECOND = 20;
    /** 两下之间隔这么久：攻击冷却走满，上一句也看得完。 */
    private static final int BETWEEN = 34;
    private static final int BLOWS = 6;
    /** 劫匪站在正南这么远，够得着，人也看得全。 */
    private static final double APART = 2.6;
    private static final int FOV = 70;

    private ClientGameTestContext context;
    private TestServerContext host;

    static boolean only() {
        // 点名只拍这一段时，别的录像都让开。
        return System.getProperty("meridian.passersby.take", "").equals(TAKE);
    }

    @Override
    public void runTest(ClientGameTestContext test) {
        if (!only()) {
            return;
        }
        context = test;
        try (var world = test.worldBuilder().create()) {
            host = world.getServer();
            for (String command : List.of("time set noon", "weather clear", "gamerule advance_time false",
                    "gamerule spawn_mobs false", "gamemode survival @a",
                    "effect give @a resistance infinite 255 true", "effect give @a saturation infinite 255 true",
                    "fill -10 " + FLOOR + " -10 10 " + FLOOR + " 12 minecraft:spruce_planks",
                    "fill -10 " + STAND + " -10 10 " + (STAND + 7) + " 12 minecraft:air",
                    "fill -10 " + STAND + " 9 10 " + (STAND + 5) + " 9 minecraft:stone_bricks")) {
                host.runCommand(command);
            }
            world.getConnection().waitForChunksRender();
            context.runOnClient(client -> client.options.fov().set(FOV));
            var said = new LinkedHashSet<String>();
            said.addAll(fight("saber", "meridian_forge:dingda_saber", Items.AIR, "刀锋"));
            said.addAll(fight("staff", "meridian_forge:dingda_staff", Items.AIR, "棍子"));
            said.addAll(fight("spear", "meridian_forge:dingda_spear", Items.AIR, "枪尖"));
            said.addAll(fight("fist", "minecraft:air", Items.AIR, "拳头"));
            said.addAll(fight("armor", "meridian_forge:dingda_saber", Items.IRON_CHESTPLATE, "甲"));
            context.runOnClient(client -> HitWordsSettings.set(false));
            check(fight("off", "meridian_forge:dingda_saber", Items.AIR, "").isEmpty(), "关了开关还在出字");
            context.runOnClient(client -> {
                HitWordsSettings.set(true);
                InventoryUiClient.runtime().uiVersion(UiVersion.CLASSIC);
            });
            said.addAll(fight("classic", "meridian_forge:dingda_saber", Items.AIR, "刀锋"));
            check(said.stream().noneMatch(line -> line.contains("meridian") || line.contains("%")),
                    "有没翻译出来的句子：" + said);
            Files.writeString(Path.of("../passersby-client-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** 打一段，返回这一段里屏幕上出过的句子；{@code word} 至少要在其中一句里出现，空串不查。 */
    private Set<String> fight(String name, String weapon, Item armor, String word) throws IOException {
        Path folder = FRAMES.resolve(name);
        Files.createDirectories(folder);
        // 上一趟留下的帧先清掉，免得混进片子。
        try (var old = Files.newDirectoryStream(folder)) {
            for (var file : old) {
                Files.delete(file);
            }
        }
        host.runCommand("kill @e[type=!player]");
        host.runCommand("tp @a 0.5 " + STAND + " 0.5 0 8");
        host.runOnServer(server -> {
            var player = player(server);
            player.getInventory().clearContent();
            player.getInventory().setSelectedSlot(0);
            player.getInventory().setItem(0, new ItemStack(item(weapon)));
            bandit(player, armor);
        });
        // 上一段的字先淡完，镜头也落稳。
        context.waitTicks(SETTLE + HitLineQueue.LIFE_TICKS);
        context.getInput().lookAt(0, 8);
        var said = new LinkedHashSet<String>();
        var log = new ArrayList<String>();
        int frame = roll(folder, 0, SECOND / 2, said, log);
        for (int blow = 0; blow < BLOWS; blow++) {
            // 打死了就换一个，接着打。
            host.runOnServer(server -> {
                var player = player(server);
                if (player.level().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(APART * 2),
                        Mob::isAlive).isEmpty()) {
                    bandit(player, armor);
                }
            });
            context.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_LEFT);
            frame = roll(folder, frame, BETWEEN, said, log);
        }
        frame = roll(folder, frame, SECOND, said, log);
        Files.write(folder.resolve("lines.tsv"), log);
        check(word.isEmpty() || said.size() >= 3 && said.stream().anyMatch(line -> line.contains(word)),
                name + " 出的句子不够或没说到「" + word + "」：" + said);
        return said;
    }

    private int roll(Path folder, int from, int ticks, Set<String> said, List<String> log) {
        for (int tick = 0; tick < ticks; tick++) {
            int number = from + tick;
            var file = folder.resolve("%05d.png".formatted(number));
            List<String> lines = context.computeOnClient(client -> {
                // 这里只看打中的那几行，进服提示、进度、路人闲话都清掉。
                client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
                // 带界面的画面按窗口大小截，别的尺寸会被裁掉；合片要偶数边长。
                var window = client.getWindow();
                ClientFrames.capture(client, file, window.getWidth() / 2 * 2, window.getHeight() / 2 * 2);
                return HitWordsHud.showing();
            });
            check(lines.size() <= HitLineQueue.MAX_LINES, "同时出了太多行：" + lines);
            said.addAll(lines);
            log.add(number + "\t" + String.join("\t", lines));
            context.waitTick();
        }
        return from + ticks;
    }

    private static void bandit(ServerPlayer player, Item armor) {
        // 站着不还手的山贼：这里看的是字，不是对打。
        var mob = EntityTypes.VINDICATOR.create(player.level(), EntitySpawnReason.COMMAND);
        mob.snapTo(player.getX(), player.getY(), player.getZ() + APART, 180, 0);
        mob.setYBodyRot(180);
        mob.setYHeadRot(180);
        mob.setNoAi(true /* noAi */);
        StorySkins.dress(mob, "bandit");
        player.level().addFreshEntity(mob);
        if (armor != Items.AIR) {
            mob.setItemSlot(EquipmentSlot.CHEST, new ItemStack(armor));
        }
    }

    private static Item item(String id) {
        var key = Identifier.parse(id);
        check(BuiltInRegistries.ITEM.containsKey(key), "游戏里没有这件东西：" + id);
        return BuiltInRegistries.ITEM.getValue(key);
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }

    private static void check(boolean held, String message) {
        if (!held) {
            throw new AssertionError(message);
        }
    }
}
