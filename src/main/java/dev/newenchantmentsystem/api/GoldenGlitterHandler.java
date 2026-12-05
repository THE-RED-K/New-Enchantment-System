package dev.newenchantmentsystem.api;

import dev.newenchantmentsystem.init.ModEnchantments;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.monster.piglin.PiglinAi;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEquipmentChangeEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * 金光闪闪（Golden Glitter）附魔的效果处理（非 Mixin 部分）。
 * <p>
 * 行为分两条：
 * <ul>
 *   <li><b>视为金质</b>：携带本附魔物品的玩家被猪灵视为"穿金"。该判定由
 *       {@code PiglinAiMixin} 钩住 {@code PiglinAi.isWearingGold} 实现，本类只提供
 *       判定辅助方法 {@link #hasGoldenGlitter(Player)}。</li>
 *   <li><b>亮出真金即敌意</b>：携带者主/副手亮出真正的金质物品时，调用原版公开 API
 *       {@link PiglinAi#angerNearbyPiglins(Player, boolean)}，使 16 格内能看到携带者的
 *       猪灵立即进入 600 tick 的愤怒状态（立即对携带者产生敌意）。</li>
 * </ul>
 * <p>
 * 注意"真正的金质物品"判定使用原版 {@link ItemTags#PIGLIN_LOVED}（{@code #minecraft:piglin_loved}）
 * 标签——该标签在这里仅用于<b>识别玩家手中的原版金质物品</b>（金锭/金粒/金块等），
 * 而"附魔物品被视为金质"完全由附魔检测逻辑实现，未把任何物品写入或复用该标签，符合
 * "不通过复用原版猪灵喜欢标签来实现附魔效果"的约束。
 * <p>
 * <b>性能设计</b>：{@link #hasGoldenGlitter(Player)} 会被猪灵传感器每 tick 反复调用
 * （{@code PiglinAi.isWearingGold} / {@code isPlayerHoldingLovedItem}），直接扫描装备槽
 * 会造成"猪灵数量 × 玩家数量 × 槽位数"级的 NBT 查询。因此这里做了两级优化：
 * <ol>
 *   <li>结果按玩家缓存（{@link WeakHashMap}，玩家卸载即回收）；</li>
 *   <li>{@link LivingEquipmentChangeEvent} 使缓存失效。主手切换选中槽不会触发该事件，
 *       故缓存条目额外记录 {@code inventory.selected}，变化即视为失效。</li>
 * </ol>
 * 另外主动敌意检查降频到 1 秒一次（猪灵愤怒持续 600 tick，无需每 tick 刷新），
 * 并先做 2 个槽位的便宜判断、再做附魔判定。
 */
public class GoldenGlitterHandler {

    /** 主动性敌意检查间隔：20 tick = 1 秒（愤怒本身持续 600 tick）。 */
    private static final int ANGER_CHECK_INTERVAL = 20;

    /**
     * 附魔存在性缓存。键为玩家（弱引用），仅服务端主线程访问，无需同步。
     */
    private static final Map<Player, CacheEntry> CACHE = new WeakHashMap<>();

    private GoldenGlitterHandler() {
    }

    /** 缓存条目：记录计算时的主手选中槽，槽位变化即失效（主手切换不触发装备事件）。 */
    private record CacheEntry(int selectedSlot, boolean hasGlitter) {
    }

    /**
     * 玩家身上任一装备/手持槽位（含主手、副手）是否带有金光闪闪附魔。
     * 结果带缓存，见类注释的"性能设计"。
     */
    public static boolean hasGoldenGlitter(Player player) {
        int selected = player.getInventory().selected;
        CacheEntry cached = CACHE.get(player);
        if (cached != null && cached.selectedSlot() == selected) {
            return cached.hasGlitter();
        }
        boolean result = computeHasGoldenGlitter(player);
        CACHE.put(player, new CacheEntry(selected, result));
        return result;
    }

    private static boolean computeHasGoldenGlitter(Player player) {
        // 四件护甲
        for (ItemStack stack : player.getArmorSlots()) {
            if (stack.getEnchantmentLevel(ModEnchantments.GOLDEN_GLITTER.get()) > 0) {
                return true;
            }
        }
        // 主手 + 副手（BODY 槽在 1.20.1 仅供狼铠使用，玩家恒为空，不检查）
        return player.getMainHandItem().getEnchantmentLevel(ModEnchantments.GOLDEN_GLITTER.get()) > 0
                || player.getOffhandItem().getEnchantmentLevel(ModEnchantments.GOLDEN_GLITTER.get()) > 0;
    }

    /**
     * 装备变化：① 失效附魔缓存（覆盖护甲与副手；主手切换由 selected 比较兜住）；
     * ② 若换上带金光闪闪的装备且正手持真金，立即激起猪灵敌意，不必等下一次 1 秒轮询。
     */
    @SubscribeEvent
    public static void onEquipmentChange(LivingEquipmentChangeEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        CACHE.remove(player);
        if (!Config.isLoaded() || player.level().isClientSide) {
            return;
        }
        if (isHoldingRealGold(player) && hasGoldenGlitter(player)) {
            PiglinAi.angerNearbyPiglins(player, true);
        }
    }

    /**
     * 玩家主手或副手是否持有"真正的金质物品"（原版猪灵视为金质的物品集合）。
     */
    public static boolean isHoldingRealGold(Player player) {
        return player.getMainHandItem().is(ItemTags.PIGLIN_LOVED)
                || player.getOffhandItem().is(ItemTags.PIGLIN_LOVED);
    }

    /**
     * 每 1 秒检查：携带金光闪闪的玩家若在猪灵视野内亮出真正的金质物品，
     * 立即激起周围猪灵的敌意。仅在服务端处理。
     */
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Player player = event.player;
        if (!Config.isLoaded() || player.level().isClientSide) {
            return;
        }
        if (player.tickCount % ANGER_CHECK_INTERVAL != 0) {
            return;
        }
        // 先做 2 个槽位的便宜判断，命中后才查附魔（缓存命中）
        if (!isHoldingRealGold(player) || !hasGoldenGlitter(player)) {
            return;
        }
        PiglinAi.angerNearbyPiglins(player, true);
    }
}
