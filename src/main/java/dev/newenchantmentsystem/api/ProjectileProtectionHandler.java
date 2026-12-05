package dev.newenchantmentsystem.api;

import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * 弹射物保护的专属风味效果：被弹射物命中后按等级延长"无敌帧"
 * （{@code LivingEntity.invulnerableTime}），每级 +10%（默认），满级翻倍。
 * <p>
 * 弹射物保护是四类专项保护中唯一在原版没有任何附加效果的一个，因此给它一个
 * 与定位匹配的风味：面对骷髅/掠夺者/弩手时降低连续命中的 DPS，而非再叠加一层减伤。
 * <p>
 * <b>为何可用事件实现</b>：{@code LivingHurtEvent} 在 {@code LivingEntity.actuallyHurt}
 * 开头触发，而 {@code hurt} 中 {@code this.invulnerableTime = 20} 在调用
 * {@code actuallyHurt} 之前完成（字节码已确认），所以事件内修改该字段不会被覆盖，
 * 无需 mixin，符合本模组"能事件化就事件化"的原则。
 * <p>
 * <b>防累积</b>：仅当处于原版基准值（≤20 tick）时才加成。无敌帧内的二次受伤不会重复
 * 叠加，其他 mod 已延长过的窗口也保持原样，避免与战斗类 mod 互相放大。
 */
public final class ProjectileProtectionHandler {

    /** 原版 {@code LivingEntity.hurt} 中设置的无敌帧基准（20 tick = 1 秒）。 */
    private static final int VANILLA_INVULNERABLE_TIME = 20;

    private ProjectileProtectionHandler() {
    }

    @SubscribeEvent
    public static void onLivingHurt(LivingHurtEvent event) {
        if (!Config.isLoaded()) {
            return;
        }
        // 仅弹射物伤害触发；近战/爆炸/魔法一律不受影响
        if (!event.getSource().is(DamageTypeTags.IS_PROJECTILE)) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (entity == null || entity.level().isClientSide) {
            return;
        }
        int level = EnchantmentHelper.getEnchantmentLevel(Enchantments.PROJECTILE_PROTECTION, entity);
        if (level <= 0) {
            return;
        }
        if (entity.invulnerableTime > VANILLA_INVULNERABLE_TIME) {
            return;
        }
        float perLevel = Config.PROJECTILE_PROTECTION_INVULNERABLE_PER_LEVEL.get().floatValue();
        entity.invulnerableTime += (int) (VANILLA_INVULNERABLE_TIME * perLevel * level);
    }
}
