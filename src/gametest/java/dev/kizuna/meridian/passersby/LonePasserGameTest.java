package dev.kizuna.meridian.passersby;

import static dev.kizuna.meridian.passersby.PasserPlace.TIMEOUT;
import static dev.kizuna.meridian.passersby.PasserPlace.everySecond;
import static dev.kizuna.meridian.passersby.PasserPlace.waitUntil;

import dev.kizuna.meridian.passersby.rules.PasserKind;
import dev.kizuna.meridian.passersby.rules.PasserSettings;
import dev.kizuna.meridian.passersby.world.PasserSchedule;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 收旧货的、带伤赶路的：按钮点得动，东西和钱真的换手，谈完人接着走。 */
public final class LonePasserGameTest {
    private static final String SCRAP = "passer.meridian_passersby.scrap_buyer.";
    private static final String WOUNDED = "passer.meridian_passersby.wounded.";
    static final Identifier CASH = Identifier.parse("meridian_currency:copper_cash");
    private static final Identifier CLOTH = Identifier.parse("meridian_medical:cloth_strip");
    /** 量跛行快慢量这么多刻。 */
    private static final int LIMPED = 160;

    static PasserSchedule schedule() {
        return new PasserSchedule(PasserSettings.defaults());
    }

    static ItemStack stack(Identifier id, int count) {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(id).orElseThrow(), count);
    }

    static int cash(ServerPlayer player) {
        return player.getInventory().countItem(stack(CASH, 1).getItem());
    }

    /** 点最近一行里写着这个键的按钮。 */
    static void click(GameTestHelper test, PasserPlace place, String key) {
        for (Component row : place.chat().reversed()) {
            for (Component part : row.toFlatList()) {
                Style style = part.getStyle();
                if (style.getClickEvent() instanceof ClickEvent.Custom click
                        && part.getString().contains(Component.translatable(key).getString())) {
                    new ServerboundCustomClickActionPacket(click.id(), click.payload()).handle(place.player().connection);
                    return;
                }
            }
        }
        test.fail(Component.literal("没有这个按钮：" + key));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void scrapBuyerPaysForOldIron(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, 3);
        place.send(schedule(), PasserKind.SCRAP_BUYER, group -> place.meet(group, mob -> {
            ServerPlayer player = place.player();
            player.getInventory().clearContent();
            player.getInventory().add(new ItemStack(Items.IRON_SWORD));
            group.talk(player, mob);
            test.assertTrue(place.heard().getLast().equals(SCRAP + "greet"), "开口说的是 " + place.heard());
            click(test, place, SCRAP + "option.sell");
            click(test, place, SCRAP + "option.take");
            test.assertTrue(player.getInventory().countItem(Items.IRON_SWORD) == 0, "剑没收走");
            test.assertTrue(cash(player) > 0, "没给钱");
            click(test, place, SCRAP + "option.leave");
            var stopped = mob.position();
            everySecond(test, group);
            waitUntil(test, () -> mob.position().distanceTo(stopped) > 6, () -> {
                group.dismiss();
                place.close();
            });
        }));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void propsNeverReachThePlayer(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, 15);
        place.send(schedule(), PasserKind.SCRAP_BUYER, group -> place.meet(group, mob -> {
            test.assertTrue(mob.getMainHandItem().is(PasserItems.SCRAP_LOAD), "没挑着担子");
            // 原版村民挨近玩家会把主手清空，担子得自己回到手里。
            mob.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            waitUntil(test, () -> mob.getMainHandItem().is(PasserItems.SCRAP_LOAD), () -> {
                PasserProps.show(mob, EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
                test.assertFalse(mob.getMainHandItem().is(Items.IRON_SWORD), "举着看的是真剑");
                PasserProps.ground(mob, PasserProps.Ground.LANDED);
                PasserProps.ground(mob, PasserProps.Ground.SPREAD);
                var around = mob.getBoundingBox().inflate(8);
                var level = test.getLevel();
                test.assertTrue(level.getEntitiesOfClass(Display.ItemDisplay.class, around).size() == 1, "脚边不止一副担子");
                mob.hurtServer(level, level.damageSources().genericKill(), Float.MAX_VALUE);
                mob.spawnAtLocation(level, new ItemStack(PasserItems.BANDAGE_STRIP));
                long killed = level.getGameTime();
                waitUntil(test, () -> level.getGameTime() >= killed + 5, () -> {
                    test.assertTrue(level.getEntitiesOfClass(Display.ItemDisplay.class, around).isEmpty(), "人没了担子还在");
                    test.assertTrue(level.getEntitiesOfClass(ItemEntity.class, around,
                            item -> PasserItems.isProp(item.getItem())).isEmpty(), "道具掉在地上了");
                    group.dismiss();
                    place.close();
                });
            });
        }));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void treasuredGearIsNotBoughtByMistake(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, 4);
        place.send(schedule(), PasserKind.SCRAP_BUYER, group -> place.meet(group, mob -> {
            ServerPlayer player = place.player();
            player.getInventory().clearContent();
            ItemStack named = new ItemStack(Items.DIAMOND_SWORD);
            named.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("传家剑"));
            player.getInventory().add(named);
            group.talk(player, mob);
            test.assertTrue(place.heard().getLast().equals(SCRAP + "nothing"), "起过名字的剑也要收：" + place.heard());
            group.dismiss();
            place.close();
        }));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void bandagedPorterPaysBackAndWalksFaster(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, 5);
        place.send(schedule(), PasserKind.WOUNDED, group -> place.meet(group, mob -> {
            ServerPlayer player = place.player();
            player.getInventory().clearContent();
            player.getInventory().add(stack(CLOTH, 1));
            group.talk(player, mob);
            click(test, place, WOUNDED + "option.tend");
            test.assertTrue(player.getInventory().countItem(stack(CLOTH, 1).getItem()) == 0, "布没用掉");
            everySecond(test, group);
            waitUntil(test, () -> place.heard().getLast().startsWith(WOUNDED + "tended"), () -> {
                boolean paid = cash(player) > 0 || !player.getInventory().isEmpty();
                test.assertTrue(paid, "没给谢礼");
                var stopped = mob.position();
                waitUntil(test, () -> mob.position().distanceTo(stopped) > 6, () -> {
                    group.dismiss();
                    place.close();
                });
            });
        }));
    }

    @GameTest(maxTicks = TIMEOUT)
    public void robbedPorterGivesUpHisPurseOnce(GameTestHelper test) {
        PasserPlace place = PasserPlace.open(test, 6);
        place.send(schedule(), PasserKind.WOUNDED, group -> place.meet(group, mob -> {
            ServerPlayer player = place.player();
            player.getInventory().clearContent();
            group.talk(player, mob);
            click(test, place, WOUNDED + "option.rob");
            int taken = cash(player);
            test.assertTrue(taken > 0 && place.heard().getLast().equals(WOUNDED + "robbed"), "没抢到：" + taken);
            group.talk(player, mob);
            test.assertTrue(place.heard().getLast().equals(WOUNDED + "wary") && cash(player) == taken, "还能再谈");
            everySecond(test, group);
            // 迈开步以后再量：跛行的剪辑一秒迈一格，快了慢了脚都打滑。
            var stopped = mob.position();
            waitUntil(test, () -> mob.position().distanceTo(stopped) > 2, () -> {
                var from = mob.position();
                long at = test.getLevel().getGameTime();
                waitUntil(test, () -> test.getLevel().getGameTime() >= at + LIMPED, () -> {
                    double pace = mob.position().distanceTo(from) * 20 / LIMPED;
                    test.assertTrue(pace > 0.7 && pace < 1.4, "跛行每秒走了 " + pace + " 格");
                    group.dismiss();
                    place.close();
                });
            });
        }));
    }
}
