package dev.newenchantmentsystem.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.newenchantmentsystem.api.Config;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Explosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 爆炸保护的"爆炸击退减免"风味效果：每级减少 10% 爆炸击退（默认），满级不再被炸飞。
 * <p>
 * 原版已有该效果，但系数是 15%/级且只认原版 4 级上限（{@code ProtectionEnchantment
 * .getExplosionKnockbackAfterDampener}，在 {@code Explosion.explode()} 的击退计算中调用）。
 * 本模组把爆炸保护提到 10 级并把减伤改为 3%/级加算，继续沿用 15% 会让"等级曲线"与
 * 减伤体系脱节，因此这里按 {@code blastProtectionKnockbackPerLevel}（默认 10%）重新接管，
 * 与魔法保护的燃烧减免、弹射物保护的无敌帧延长共用"每级 10%"的统一语言。
 * <p>
 * 注入器用 {@code @WrapOperation}（MixinExtras）：需要拿到被击退的 {@link LivingEntity}
 * 才能读附魔等级，而 {@code @ModifyExpressionValue} 无法捕获调用参数。
 */
@Mixin(Explosion.class)
public abstract class ExplosionKnockbackMixin {

    @WrapOperation(
            method = "explode",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/item/enchantment/ProtectionEnchantment;"
                           + "getExplosionKnockbackAfterDampener(Lnet/minecraft/world/entity/LivingEntity;D)D"))
    private double nes$blastProtectionKnockback(LivingEntity entity, double knockback, Operation<Double> original) {
        if (!Config.isLoaded() || entity == null) {
            return original.call(entity, knockback);
        }
        int level = EnchantmentHelper.getEnchantmentLevel(Enchantments.BLAST_PROTECTION, entity);
        if (level <= 0) {
            return knockback;
        }
        float reduction = Math.min(level * Config.BLAST_PROTECTION_KNOCKBACK_PER_LEVEL.get().floatValue(), 1.0F);
        return knockback * Math.max(0.0D, 1.0D - reduction);
    }
}
