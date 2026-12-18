package dev.kizuna.meridian.passersby;

import com.mojang.math.Transformation;
import dev.kizuna.meridian.passersby.mixin.DisplayInvoker;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 路人手里拿的、脚边放的道具。都是空壳：不掉落，掉成物品实体的当场清掉，玩家拿不到；脚边的随主人一起清。
 * 只在服务端主线程用。
 */
public final class PasserProps {
    static final String GROUND_TAG = "meridian_passersby.prop";

    /** 筐担落在地上的两副样子，位置由 {@code handoff/passersby-012/props/build.py} 从剪辑反算：+X 他左手边，+Z 正前，单位格。 */
    public enum Ground {
        /** 刚着地，扁担还搭在右肩上。 */
        LANDED(PasserItems.SCRAP_LOAD, -0.3241F, 0.0736F, 1),
        /** 扁担靠在左肩窝，前头的筐开着盖；模型缩了一半存，放大一倍摆。 */
        SPREAD(PasserItems.SCRAP_LOAD_DOWN, -0.125F, 0.125F, 2);

        private final Item item;
        private final Transformation place;

        Ground(Item item, float left, float ahead, float scale) {
            this.item = item;
            this.place = new Transformation(new Vector3f(left, 0.5F, ahead), new Quaternionf(),
                    new Vector3f(scale, scale, scale), new Quaternionf());
        }
    }

    private static final class Held {
        private final Mob mob;
        private final Map<EquipmentSlot, ItemStack> hands = new EnumMap<>(EquipmentSlot.class);

        private Held(Mob mob) {
            this.mob = mob;
        }
    }

    private static final Map<UUID, Held> HELD = new HashMap<>();
    /** 路人 → 他脚边那副道具。 */
    private static final Map<Mob, Display.ItemDisplay> GROUNDED = new HashMap<>();
    private static final List<Entity> STRAY = new ArrayList<>();

    private PasserProps() { }

    static void register() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            // 加载回调里不直接删实体，本刻末尾再清。
            if (entity instanceof ItemEntity item && PasserItems.isProp(item.getItem())
                    || entity instanceof Display.ItemDisplay display && display.entityTags().contains(GROUND_TAG)
                    && !GROUNDED.containsValue(display)) {
                STRAY.add(entity);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> tick());
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            HELD.clear();
            GROUNDED.clear();
            STRAY.clear();
        });
    }

    /** 拿在手里，一直拿到 {@link #empty}。原版村民挨近玩家会清空主手，这里每刻补回去。 */
    public static void hold(Mob mob, EquipmentSlot slot, Item item) {
        hold(mob, slot, new ItemStack(item));
    }

    /** 手里拿一件看着像 real 的东西。只借外观，不是真的那件，免得凭空多出一件来。 */
    public static void show(Mob mob, EquipmentSlot slot, ItemStack real) {
        ItemStack look = new ItemStack(PasserItems.OLD_WARE);
        look.set(DataComponents.ITEM_MODEL, real.get(DataComponents.ITEM_MODEL));
        hold(mob, slot, look);
    }

    private static void hold(Mob mob, EquipmentSlot slot, ItemStack stack) {
        HELD.computeIfAbsent(mob.getUUID(), id -> new Held(mob)).hands.put(slot, stack);
        place(mob, slot, stack);
    }

    private static void place(Mob mob, EquipmentSlot slot, ItemStack stack) {
        mob.setItemSlot(slot, stack.copy());
        mob.setDropChance(slot, 0);
    }

    /** 放下这只手里的道具；手里是别的东西就不动。 */
    public static void empty(Mob mob, EquipmentSlot slot) {
        Held held = HELD.get(mob.getUUID());
        if (held != null && held.hands.remove(slot) != null && PasserItems.isProp(mob.getItemBySlot(slot))) {
            mob.setItemSlot(slot, ItemStack.EMPTY);
        }
    }

    /** 放在脚边；已经放着一副就换成这副，位置照头一副放下时的站位。 */
    public static void ground(Mob mob, Ground ground) {
        if (!(mob.level() instanceof ServerLevel level)) {
            return;
        }
        Display.ItemDisplay display = GROUNDED.get(mob);
        boolean fresh = display == null || display.isRemoved();
        if (fresh) {
            display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.TRIGGERED);
            if (display == null) {
                return;
            }
            display.snapTo(mob.getX(), mob.getY(), mob.getZ(), mob.yBodyRot, 0);
            display.addTag(GROUND_TAG);
        }
        display.getSlot(0).set(new ItemStack(ground.item));
        ((DisplayInvoker) display).meridianPassersby$setTransformation(ground.place);
        if (fresh) {
            // 先登记再进世界，不然加载回调会把它当成没主的清掉。
            GROUNDED.put(mob, display);
            level.addFreshEntity(display);
        }
    }

    /** 收走脚边那副。 */
    public static void lift(Mob mob) {
        Display.ItemDisplay display = GROUNDED.remove(mob);
        if (display != null) {
            display.discard();
        }
    }

    public static boolean grounded(Mob mob) {
        return GROUNDED.containsKey(mob);
    }

    private static void tick() {
        STRAY.forEach(Entity::discard);
        STRAY.clear();
        HELD.values().removeIf(held -> held.mob.isRemoved() || !held.mob.isAlive() || held.hands.isEmpty());
        for (Held held : HELD.values()) {
            held.hands.forEach((slot, stack) -> {
                if (!ItemStack.isSameItemSameComponents(held.mob.getItemBySlot(slot), stack)) {
                    place(held.mob, slot, stack);
                }
            });
        }
        GROUNDED.entrySet().removeIf(entry -> {
            if (!entry.getKey().isRemoved() && entry.getKey().isAlive()) {
                return false;
            }
            entry.getValue().discard();
            return true;
        });
    }
}
