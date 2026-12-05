package dev.newenchantmentsystem.api;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.eventbus.api.Event;

/**
 * 百分比保护减伤计算事件：在 {@code LivingEntityProtectionMixin} 按附魔等级汇总出
 * 减伤比例之后、应用到实际伤害之前派发，允许监听方读取并<b>修改</b>最终比例。
 * <p>
 * <b>存在的意义</b>：本模组以 mixin 完全接管了原版 EPF（附魔点数）减伤体系。这对
 * "保护类 mod"意味着硬冲突——它们通常也注入 {@code getDamageAfterMagicAbsorb}。
 * 本事件提供了一条<b>不依赖 mixin 的协作通道</b>：其他模组可以监听本事件来叠加、
 * 削减或钳制减伤，而不必与本体争抢同一注入点。
 * <p>
 * <b>语义</b>：{@code totalReduction} 是"直接从伤害中扣除的比例"，
 * 最终伤害 = {@code damage × max(0, 1 − totalReduction)}；值 &gt; 1 表示完全免疫
 * （本模组刻意允许加算超过 100%）。监听方可自由设置该值。
 * <p>
 * <b>派发条件</b>：
 * <ul>
 *   <li>仅在服务端伤害结算路径上派发；</li>
 *   <li>仅当本次减伤比例大于 0 时派发——"无保护附魔"的普通伤害不会创建事件对象，
 *       从而不让本扩展点给最高频的受伤路径带来额外分配。</li>
 * </ul>
 * 注意：事件只覆盖"保护类附魔带来的减伤"，不含护甲减伤
 * （护甲走 {@code CombatRules.getDamageAfterAbsorb}，由护甲系统/原版处理）。
 */
@SuppressWarnings("unused")
public class ProtectionReductionEvent extends Event {

    private final LivingEntity entity;
    private final DamageSource source;
    private float totalReduction;

    public ProtectionReductionEvent(LivingEntity entity, DamageSource source, float totalReduction) {
        this.entity = entity;
        this.source = source;
        this.totalReduction = totalReduction;
    }

    /** 受到伤害的实体。 */
    public LivingEntity getEntity() {
        return entity;
    }

    /** 伤害来源（可用于按伤害类型区分处理）。 */
    public DamageSource getSource() {
        return source;
    }

    /** 当前汇总的减伤比例（1.0 = 100% 减免，可 &gt; 1 表示免疫）。 */
    public float getTotalReduction() {
        return totalReduction;
    }

    /** 覆盖减伤比例；负值会被最终计算钳制为 0 效果。 */
    public void setTotalReduction(float totalReduction) {
        this.totalReduction = totalReduction;
    }
}
