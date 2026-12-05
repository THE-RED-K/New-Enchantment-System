package dev.newenchantmentsystem.mixin;

import dev.newenchantmentsystem.api.Config;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ProtectionEnchantment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 放宽原版保护类附魔（{@link ProtectionEnchantment}）之间的兼容性——受配置
 * {@link Config#ENABLE_PROTECTION_COMPATIBILITY} 控制，默认关闭（保持原版互斥）。
 * <p>
 * 原版 {@code checkCompatibility} 规定同类型互斥，且除摔落缓冲外不同保护类型
 * （保护/火焰/爆炸/弹射物）也互斥——那是为点数（EPF）系统做的平衡。配置开启后
 * 放开该限制：原版保护类附魔之间均可共存（相同附魔的重复仍由
 * {@link Enchantment#isCompatibleWith} 的自身判断阻止）。
 * <p>
 * <b>魔法保护不在此 mixin 覆盖范围</b>：{@code MagicProtectionEnchantment} 继承
 * {@link Enchantment} 而非 {@code ProtectionEnchantment}，且双方互斥规则注册在
 * {@code EnchantmentRules}，由 {@code EnchantmentMixin} 拦截。魔法保护的解锁在
 * {@code EnchantmentRules.isExclusive} 的查询层随同一配置生效，见该类注释。
 */
@Mixin(ProtectionEnchantment.class)
public abstract class ProtectionCompatibilityMixin {

    @Inject(method = "checkCompatibility", at = @At("HEAD"), cancellable = true)
    private void nes$allowAllProtections(Enchantment pOther, CallbackInfoReturnable<Boolean> cir) {
        if (!Config.isLoaded() || !Config.ENABLE_PROTECTION_COMPATIBILITY.get()) {
            return;
        }
        cir.setReturnValue(true);
    }
}
