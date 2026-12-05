package dev.newenchantmentsystem.mixin;

import dev.newenchantmentsystem.api.Config;
import dev.newenchantmentsystem.init.ModEnchantments;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 魔法保护的"药水效果时长"风味效果：正面效果更长、负面效果更短，每级 ±2%（默认）。
 * <p>
 * <b>为什么改"流速"而不是改时长</b>：若直接改 {@code MobEffectInstance.duration}，玩家可以
 * "先喝药取得完整时长 → 临时穿上魔法保护把正面效果拉长 → 脱掉装备"，从而白嫖永久增益
 * （脱装后已延长的时长不会回收）。因此本类只调整 {@code tickDownDuration()} 的<b>递减速率</b>：
 * 正面效果的时长字段从不被直接增加，增益必须持续穿戴才成立，脱下即刻恢复原流速。
 * <p>
 * <b>实现方式（计数，非随机）</b>：用 {@code @Unique} 的亚 tick 累加器 {@code nes$tickDebt}
 * 把小数速率累积成整 tick 步进——每 tick 累加一次速率，累计达到 1 才递减一次：
 * <ul>
 *   <li>正面效果速率 &lt; 1：部分 tick 完全跳过递减（效果被拉长）；</li>
 *   <li>负面效果速率 &gt; 1：累计达到 2 以上时，在原有 1 次递减之外<b>额外递减</b>
 *       （效果被缩短）；</li>
 *   <li>中性效果 / 无穿戴者速率恰好 1：逐 tick 与原版完全一致。</li>
 * </ul>
 * <p>
 * <b>正负判定</b>：统一走 {@link MobEffect#getCategory()}（{@link MobEffectCategory}），
 * 不硬编码任何原版效果实例，因此自动适配第三方 mod 的药水效果。
 * <p>
 * <b>边际行为</b>（{@code magicProtectionEffectDurationPerLevel} 可被配置得较大）：
 * <ul>
 *   <li>正面：时长倍率 {@code 1 + per×level} 单调递增，无上限问题，仅变长；</li>
 *   <li>负面：期望倍率 {@code 1 − per×level}。当 {@code per×level ≥ 1} 时倍率归零或为负，
 *       按"效果立即结束"处理（{@code duration = 0}）——对负面效果而言缩短是不可逆的纯收益，
 *       不存在换装白嫖空间，故此处可以直接清零而不违反流速原则；同时也避免了除零/负数时长。</li>
 * </ul>
 * <p>
 * 注入器说明：这里刻意不使用 {@code @WrapOperation}——目标 {@code tickDownDuration()} 是
 * 私有方法调用（INVOKESPECIAL），WrapOperation 的 handler 签名与 {@code Operation.call()}
 * 参数校验对该形态要求苛刻，容易触发 "Method signature does not match" /
 * "call called with the wrong parameter types"。改用标准 {@code @Inject} + {@code @Shadow}
 * 完全不依赖额外注入器，语义也更直白。
 */
@Mixin(MobEffectInstance.class)
public abstract class MobEffectRateMixin {

    /** 单 tick 最多额外执行的递减次数，防止配置极端值时单 tick 退化过度。 */
    @Unique
    private static final int MAX_EXTRA_STEPS_PER_TICK = 20;

    @Shadow
    private int duration;

    @Shadow
    public abstract MobEffect getEffect();

    /** 当前正在 tick 该效果的实体（由 {@code tick} 入口捕获；可能为 null）。 */
    @Unique
    private LivingEntity nes$owner;

    /** 亚 tick 累加器：把非整数速率累积为整 tick 步进（纯计数，无随机）。 */
    @Unique
    private float nes$tickDebt;

    /** 每次 {@code tick} 开始时记录持有者，供 {@code tickDownDuration} 读取附魔等级。 */
    @Inject(method = "tick", at = @At("HEAD"))
    private void nes$captureOwner(LivingEntity entity, Runnable onExpired, CallbackInfoReturnable<Boolean> cir) {
        this.nes$owner = entity;
    }

    @Inject(method = "tickDownDuration", at = @At("HEAD"), cancellable = true)
    private void nes$rateBasedTickDown(CallbackInfoReturnable<Integer> cir) {
        // 无限时长（INFINITE_DURATION = -1）或已结束的效果不做速率干预：
        // 无限时长的负面效果本就无法被缩短，且下面的额外递减会把它误改成有限值
        if (this.duration <= 0) {
            return;
        }

        float rate = 1.0F;
        boolean terminateImmediately = false;

        if (this.nes$owner != null) {
            int level = EnchantmentHelper.getEnchantmentLevel(ModEnchantments.MAGIC_PROTECTION.get(), this.nes$owner);
            // 先判等级再判配置：绝大多数实体没有魔法保护，可完全跳过 ConfigValue 读取
            if (level > 0 && Config.isLoaded()) {
                float perLevel = Config.MAGIC_PROTECTION_EFFECT_DURATION_PER_LEVEL.get().floatValue();
                MobEffectCategory category = this.getEffect().getCategory();
                if (category == MobEffectCategory.BENEFICIAL) {
                    // 时长 ×(1 + per×level) ⇒ 流速 = 1 /(1 + per×level) < 1
                    rate = 1.0F / (1.0F + perLevel * level);
                } else if (category == MobEffectCategory.HARMFUL) {
                    // 时长 ×(1 − per×level) ⇒ 流速 = 1 /(1 − per×level) > 1
                    float multiplier = 1.0F - perLevel * level;
                    if (multiplier <= 0.0F) {
                        terminateImmediately = true;
                    } else {
                        rate = 1.0F / multiplier;
                    }
                }
            }
        }

        if (terminateImmediately) {
            // 倍率降到 0 及以下：负面效果直接结束（缩短负面不可逆，无白嫖空间）
            this.duration = 0;
            cir.setReturnValue(0);
            return;
        }

        this.nes$tickDebt += rate;
        int steps = (int) this.nes$tickDebt;
        if (steps <= 0) {
            // 本 tick 不递减（正面效果被拉长）；返回当前值即跳过原版递减
            cir.setReturnValue(this.duration);
            return;
        }
        steps = Math.min(steps, 1 + MAX_EXTRA_STEPS_PER_TICK);
        this.nes$tickDebt -= steps;

        if (steps > 1) {
            // 额外递减 steps-1 次，剩余 1 次仍交回原版（保留 mapDuration/hiddenEffect 语义）
            int extra = steps - 1;
            this.duration = Math.max(this.duration - extra, 1);
        }
    }
}
