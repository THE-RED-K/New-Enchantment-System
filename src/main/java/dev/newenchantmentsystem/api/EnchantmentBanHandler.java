package dev.newenchantmentsystem.api;

import dev.newenchantmentsystem.init.ModEnchantments;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 被禁用附魔清除器（背包清扫）：周期性扫描玩家物品栏，处理已存在的 ban 附魔。
 * 判定统一走 {@link EnchantmentBanRegister#isBanned}，因此覆盖配置驱动的默认 ban
 * （经验修补 Mending、火焰保护 Fire Protection）以及通过
 * {@link EnchantmentBanRegister#registerBanned} 注册的任意附魔。
 * 覆盖主背包、盔甲栏与副手，同时处理普通物品（Enchantments 标签）
 * 与附魔书（StoredEnchantments 标签）。
 * <p>
 * <b>火焰保护特例（转化而非删除）</b>：默认 {@code enableFireProtection=false} 时，
 * 物品上的火焰保护被替换为<b>同等级魔法保护</b>（已有魔法保护时等级叠加并钳制到
 * 魔法保护上限），使物品"看起来像真的"，而不是凭空掉一个附魔。元素伤害本就归入
 * 魔法大类，因此该转化在数值上等价（见 {@code LivingEntityProtectionMixin}）。
 * 若魔法保护本身也被 ban，则退化为直接删除，避免"转化后下一轮又被删"的空转。
 * <p>
 * 允许魔法保护与保护/爆炸/弹射物保护共存（即使 {@code enableProtectionCompatibility=false}）：
 * 转化会产生正常途径无法得到的附魔组合，这是刻意接受的语义异常——原版正常途径本就
 * 不会同时出现保护与火焰保护，因此不存在"从合法状态退化"的情形。
 */
public class EnchantmentBanHandler {

    private static final ResourceLocation FIRE_PROTECTION_ID =
            ResourceLocation.tryParse("minecraft:fire_protection");

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        // 配置未加载时不做任何处理，防止 get() 抛异常
        if (!Config.isLoaded()) {
            return;
        }
        if (!EnchantmentBanRegister.hasBannedEnchantments()) {
            return;
        }
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Player player = event.player;
        if (player.level().isClientSide) {
            return;
        }
        // 按可配置的间隔扫描（默认 10 tick = 0.5 秒），机器卡可调大
        int scanInterval = Config.SCAN_INTERVAL.get();
        if (scanInterval <= 0 || player.tickCount % scanInterval != 0) {
            return;
        }

        Inventory inventory = player.getInventory();
        boolean changed = false;
        for (ItemStack stack : inventory.items) {
            changed |= purgeBanned(stack);
        }
        for (ItemStack stack : inventory.armor) {
            changed |= purgeBanned(stack);
        }
        for (ItemStack stack : inventory.offhand) {
            changed |= purgeBanned(stack);
        }

        // 直接改 ItemStack 的 NBT 不会触发容器同步，若不主动广播，客户端会继续显示
        // 已被处理掉的附魔（"幽灵附魔"，玩家对着它操作会发现服务端并不存在）。
        if (changed) {
            player.containerMenu.broadcastChanges();
        }
    }

    /**
     * 拾取瞬间处理：{@link EntityItemPickupEvent} 在 {@code Inventory.add} <b>之前</b>触发
     * （已由 {@code ItemEntity.playerTouch} 字节码确认：{@code onItemPickup} 在
     * {@code Inventory.add} 之前），因此直接改写掉落物本体的 NBT 就能让玩家拾取到
     * 已转化的物品——无需等待下一轮背包轮询，也无需容器同步。
     */
    @SubscribeEvent
    public static void onEntityItemPickup(EntityItemPickupEvent event) {
        if (!Config.isLoaded() || !EnchantmentBanRegister.hasBannedEnchantments()) {
            return;
        }
        Player player = event.getEntity();
        if (player == null || player.level().isClientSide) {
            return;
        }
        if (event.getItem() == null) {
            return;
        }
        purgeBanned(event.getItem().getItem());
    }

    /**
     * 处理单件物品上的 ban 附魔：火焰保护转化为同等级魔法保护，其余直接移除。
     *
     * @return 该物品是否被修改（用于决定是否需要同步客户端）
     */
    private static boolean purgeBanned(ItemStack stack) {
        if (stack.isEmpty() || !hasAnyEnchantmentTag(stack)) {
            return false;
        }
        boolean changed = false;

        // ---- 普通物品附魔（Enchantments 标签）----
        // getEnchantments 返回底层 Map，为安全起见拷贝后修改。
        Map<Enchantment, Integer> enchantments = new HashMap<>(EnchantmentHelper.getEnchantments(stack));
        if (!enchantments.isEmpty()) {
            boolean modified = false;
            int convertedLevel = 0;
            Iterator<Map.Entry<Enchantment, Integer>> iterator = enchantments.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<Enchantment, Integer> entry = iterator.next();
                if (!EnchantmentBanRegister.isBanned(entry.getKey())) {
                    continue;
                }
                if (canConvertFireProtection(entry.getKey())) {
                    convertedLevel += entry.getValue();
                }
                iterator.remove();
                modified = true;
            }
            if (convertedLevel > 0) {
                Enchantment magicProtection = ModEnchantments.MAGIC_PROTECTION.get();
                int merged = enchantments.getOrDefault(magicProtection, 0) + convertedLevel;
                enchantments.put(magicProtection, Math.min(merged, magicProtection.getMaxLevel()));
            }
            if (modified) {
                EnchantmentHelper.setEnchantments(enchantments, stack);
                changed = true;
            }
        }

        // ---- 附魔书附魔（StoredEnchantments 标签）----
        // 1.20.1 中 EnchantedBookItem.getEnchantments 直接返回该标签的 ListTag，
        // 修改后需写回。
        ListTag stored = EnchantedBookItem.getEnchantments(stack);
        if (!stored.isEmpty()) {
            boolean modified = false;
            int convertedLevel = 0;
            for (int i = stored.size() - 1; i >= 0; i--) {
                CompoundTag entry = stored.getCompound(i);
                ResourceLocation id = ResourceLocation.tryParse(entry.getString("id"));
                if (id == null || !EnchantmentBanRegister.isBanned(id)) {
                    continue;
                }
                if (canConvertFireProtection(id)) {
                    convertedLevel += entry.getInt("lvl");
                }
                stored.remove(i);
                modified = true;
            }
            if (convertedLevel > 0) {
                mergeStoredMagicProtection(stored, convertedLevel);
            }
            if (modified) {
                stack.getOrCreateTag().put(EnchantedBookItem.TAG_STORED_ENCHANTMENTS, stored);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * 廉价预检：物品是否带有附魔相关标签（普通附魔或附魔书存储附魔）。
     * <p>
     * 背包中绝大多数物品没有附魔，提前返回可避免每轮扫描为它们分配
     * {@code new HashMap<>(...)}——这是本处理器唯一的显著分配来源。
     */
    private static boolean hasAnyEnchantmentTag(ItemStack stack) {
        if (stack.isEnchanted()) {
            return true;
        }
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(EnchantedBookItem.TAG_STORED_ENCHANTMENTS);
    }

    /** 把转化得到的等级并入附魔书架上的魔法保护条目（不存在则新建）。 */
    private static void mergeStoredMagicProtection(ListTag stored, int convertedLevel) {
        String magicId = null;
        if (ModEnchantments.MAGIC_PROTECTION.getId() != null) {
            magicId = ModEnchantments.MAGIC_PROTECTION.getId().toString();
        }
        int maxLevel = ModEnchantments.MAGIC_PROTECTION.get().getMaxLevel();
        for (int i = 0; i < stored.size(); i++) {
            CompoundTag entry = stored.getCompound(i);
            if (magicId != null && magicId.equals(entry.getString("id"))) {
                // getInt 对 ShortTag/IntTag 均可读取；写回统一用 putInt（两种标签互为 NumericTag）
                entry.putInt("lvl", Math.min(entry.getInt("lvl") + convertedLevel, maxLevel));
                return;
            }
        }
        CompoundTag entry = new CompoundTag();
        if (magicId != null) {
            entry.putString("id", magicId);
        }
        entry.putInt("lvl", Math.min(convertedLevel, maxLevel));
        stored.add(entry);
    }

    /** 该附魔实例是否应被"转化"而非删除（火焰保护且魔法保护未被 ban）。 */
    private static boolean canConvertFireProtection(Enchantment enchantment) {
        return enchantment == Enchantments.FIRE_PROTECTION && fireProtectionConversionEnabled();
    }

    /** 该附魔 id 是否应被"转化"而非删除（附魔书路径）。 */
    private static boolean canConvertFireProtection(ResourceLocation enchantmentId) {
        if (FIRE_PROTECTION_ID != null) {
            return FIRE_PROTECTION_ID.equals(enchantmentId) && fireProtectionConversionEnabled();
        }
        return false;
    }

    /**
     * 是否启用火焰保护转化：仅当火焰保护被禁用（{@code enableFireProtection=false}）
     * 且魔法保护自身未被 ban 时。后者防止转化产物在下一轮扫描中又被删除。
     */
    private static boolean fireProtectionConversionEnabled() {
        return !Config.ENABLE_FIRE_PROTECTION.get()
                && !EnchantmentBanRegister.isBanned(ModEnchantments.MAGIC_PROTECTION.get());
    }
}
