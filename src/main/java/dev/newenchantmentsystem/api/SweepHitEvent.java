package dev.newenchantmentsystem.api;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.eventbus.api.Event;

/**
 * 近战命中事件：显式区分"主目标命中"与"横扫副目标命中"。
 * <p>
 * <b>存在的意义</b>：本模组的横扫被重做（{@code SweepAttackMixin}），横扫比例可达 100% 以上，
 * 因此"仅对主目标生效"的效果（如生命窃取）无法用伤害大小区分主/副目标。原实现依赖
 * {@link SweepTargetTracker} 的瞬时标签，而该标签由 {@code SweepAttackMixin} 直接写入——
 * 属于模块间的<b>隐式耦合</b>：一旦横扫逻辑被替换（例如未来由自研战斗系统接管
 * {@code Player.attack}），标签机制会静默失效，导致"仅主目标"效果错误地作用于全部目标。
 * <p>
 * 本事件把这一信息提升为公开契约：
 * <ul>
 *   <li>主目标命中（{@code Player.attack} 中对目标调用 {@code Entity.hurt} 前）：
 *       {@link #isSecondary()} 为 {@code false}，{@link #getSweepRatio()} 为 0；</li>
 *   <li>横扫副目标命中（横扫循环中对每个副目标调用 {@code LivingEntity.hurt} 前）：
 *       {@link #isSecondary()} 为 {@code true}，{@link #getSweepRatio()} 为该次横扫的伤害比例。</li>
 * </ul>
 * 事件在对应伤害结算<b>之前</b>派发（仅服务端）。
 * <p>
 * <b>迁移指引</b>：未来的战斗系统若接管近战链路，只需在等价位置派发本事件
 * （并继续维护 {@link SweepTargetTracker} 以兼容仍依赖它的逻辑），本模组及其他
 * 监听方即可无改动继续工作。
 */
@SuppressWarnings("unused")
public class SweepHitEvent extends Event {

    private final Player attacker;
    private final LivingEntity target;
    private final float sweepRatio;
    private final boolean secondary;

    public SweepHitEvent(Player attacker, LivingEntity target, float sweepRatio, boolean secondary) {
        this.attacker = attacker;
        this.target = target;
        this.sweepRatio = sweepRatio;
        this.secondary = secondary;
    }

    /** 发起攻击的玩家。 */
    public Player getAttacker() {
        return attacker;
    }

    /** 被命中的生物。 */
    public LivingEntity getTarget() {
        return target;
    }

    /** 本次横扫的伤害比例（主目标命中时为 0）。 */
    public float getSweepRatio() {
        return sweepRatio;
    }

    /** {@code true} 表示这是横扫副目标命中；{@code false} 表示攻击的主目标。 */
    public boolean isSecondary() {
        return secondary;
    }
}
