package dev.newenchantmentsystem.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.newenchantmentsystem.api.Config;
import dev.newenchantmentsystem.init.ModEnchantments;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 魔法保护的"着火时长减免"风味效果：每级减少 10% 燃烧时长（默认），满级 10 级 = 100%
 * 即无法被点燃。
 * <p>
 * <b>为何需要独立接管</b>：本模组的百分比减伤体系只覆盖
 * {@code LivingEntity.getDamageAfterMagicAbsorb}，而原版火焰保护除伤害减免外还有一条
 * 独立的"燃烧时长"链路——{@code Entity.setSecondsOnFire} 内调用
 * {@code ProtectionEnchantment.getFireAfterDampener}（按火焰保护等级 × 15% 缩短）。
 * 火焰保护被 ban 并转化为魔法保护后，该减免会丢失；本类把它补回到魔法保护上，
 * 使转化在数值上完全等价甚至更好（魔法保护上限 10 级 vs 原版火焰保护 4 级）。
 * <p>
 * <b>注入器选择</b>：目标是方法<b>内部的一次调用</b>而非方法返回值，因此必须用
 * {@code @ModifyExpressionValue}（MixinExtras）；{@code @ModifyReturnValue} 只能作用于
 * RETURN 指令，用在此处会报 "This injector can only target return instructions"。
 * <p>
 * <b>叠加关系</b>：本类在 {@code getFireAfterDampener} 的返回值之上再乘一次，
 * 因此与残留的火焰保护（怪物/第三方装备）是乘算叠加，{@code Math.max(0, …)} 兜底。
 */
@Mixin(Entity.class)
public abstract class EntityFireDurationMixin {

    @ModifyExpressionValue(
            method = "setSecondsOnFire",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/item/enchantment/ProtectionEnchantment;"
                           + "getFireAfterDampener(Lnet/minecraft/world/entity/LivingEntity;I)I"))
    private int nes$magicProtectionFireDuration(int original) {
        if (!Config.isLoaded() || !((Object) this instanceof LivingEntity living)) {
            return original;
        }
        int level = EnchantmentHelper.getEnchantmentLevel(ModEnchantments.MAGIC_PROTECTION.get(), living);
        if (level <= 0) {
            return original;
        }
        // 每级减少配置百分比，满级 10 级默认 100%：钳制到 1.0 即"无法被点燃"
        float reduction = Math.min(level * Config.MAGIC_PROTECTION_FIRE_DURATION_PER_LEVEL.get().floatValue(), 1.0F);
        return (int) (original * Math.max(0.0F, 1.0F - reduction));
    }
}
