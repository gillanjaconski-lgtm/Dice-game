package com.besson.dice_game.mobeffect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import com.besson.dice_game.DiceGameMod;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/**
 * 悬赏生物索引（阶段四）。
 *
 * <p>「占卜少女 / 网络骇客的主动技能范围无限」需要拿到<b>所有已加载维度</b>里挂着
 * {@link Bounty 悬赏}的生物。以前是靠 {@code server.getAllLevels()} → {@code level.getEntities(...)}
 * 全服实体扫描（每格区块的实体表都过一遍），目标选择器一开就吃一次开销，而且列表越长越贵。</p>
 *
 * <p>本类改成<b>事件驱动的弱引用索引</b>：</p>
 * <ul>
 *   <li>{@link #add} / {@link #remove} 由 {@link Bounty} 的效果施加 / 摘除（过期、牛奶、
 *       {@code /effect clear}）、死亡三处驱动；</li>
 *   <li>换维度 / 区块重新加载导致实体重新进入世界时，{@link EntityJoinLevelEvent} 兜底补登
 *       （实体 NBT 里存着效果，重新加载后 {@code Bounty.has} 仍为 true，所以这一条是「索引与
 *       实际状态一致」的关键补丁）；</li>
 *   <li>实体离开世界时 {@link EntityLeaveLevelEvent} 摘掉，停服 {@link ServerStoppingEvent} 清空。</li>
 * </ul>
 *
 * <p><b>为什么用 {@link WeakHashMap} 的 keySet 当集合</b>：实体引用是弱引用，即使某条路径漏了
 * {@code remove}（例如实体被直接丢弃、模组异常），GC 也能回收，不会长期钉住整个实体对象；
 * {@link #snapshotAliveLoaded()} 遍历时再顺手淘汰「已移除 / 已死 / 没挂悬赏」的失效条目。
 * {@code LivingEntity} 没有覆写 {@code hashCode/equals}，就是身份哈希，作为 WeakHashMap 的 key
 * 语义正确。</p>
 *
 * <p><b>线程安全</b>：所有方法 {@code synchronized}。索引的正常读写都在服务端主线程，
 * 但 {@link #snapshotAliveLoaded()} 可能被别的线程（例如查询类工具）碰到，加锁成本可忽略。</p>
 */
@EventBusSubscriber(modid = DiceGameMod.MOD_ID)
public final class BountyIndex {

    /** 当前挂着悬赏的生物（弱引用集合）。 */
    private static final Set<LivingEntity> TRACKED =
            Collections.newSetFromMap(new WeakHashMap<>());

    private BountyIndex() {
    }

    /** 登记一个挂着悬赏的生物（{@link Bounty#apply} 末尾调用）。 */
    public static synchronized void add(LivingEntity entity) {
        if (entity == null) {
            return;
        }
        TRACKED.add(entity);
    }

    /** 摘掉一个生物（效果过期 / 被移除 / 死亡 / 离开世界）。 */
    public static synchronized void remove(LivingEntity entity) {
        if (entity == null) {
            return;
        }
        TRACKED.remove(entity);
    }

    /** 清空索引（停服 / 切档）。 */
    public static synchronized void clear() {
        TRACKED.clear();
    }

    /** 当前索引里的条目数（调试 / 日志用，不含失效检查）。 */
    public static synchronized int size() {
        return TRACKED.size();
    }

    /**
     * 快照：所有<b>存活、未移除、所在区块已加载、且仍挂着悬赏</b>的生物。
     *
     * <p>遍历时就地淘汰失效条目（死了 / 被移除 / 效果没了 / 弱引用已被回收），
     * 所以调用方拿到的列表可以直接用，不需要再自己过滤一遍。</p>
     */
    public static synchronized List<LivingEntity> snapshotAliveLoaded() {
        List<LivingEntity> out = new ArrayList<>(TRACKED.size());
        Iterator<LivingEntity> it = TRACKED.iterator();
        while (it.hasNext()) {
            LivingEntity e = it.next();
            if (e == null) {
                it.remove();
                continue;
            }
            // 没有服务端维度 / 区块没加载 = 这一刻拿不到实体（identifier 也不可信）
            if (!(e.level() instanceof ServerLevel lvl) || !lvl.isLoaded(e.blockPosition())) {
                it.remove();
                continue;
            }
            if (e.isRemoved() || !e.isAlive() || !Bounty.has(e) || lvl.getEntity(e.getUUID()) != e) {
                it.remove();
                continue;
            }
            out.add(e);
        }
        return out;
    }

    /* ---------------- 事件兜底 ---------------- */

    /** Added fires before hasEffect necessarily reflects the new instance, including command-applied effects. */
    @SubscribeEvent
    public static void onEffectAdded(MobEffectEvent.Added event) {
        if (event.getEntity().level() instanceof ServerLevel
                && event.getEffectInstance() != null
                && event.getEffectInstance().getEffect().is(DiceGameMod.BOUNTY.getKey())) {
            add(event.getEntity());
        }
    }

    /**
     * 实体离开世界（区块卸载 / 换维度 / 被移除）：摘掉索引。
     *
     * <p>只处理服务端；摘掉之后如果实体在别的维度重新加载，{@link EntityJoinLevelEvent} 会补登。</p>
     */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel() == null || event.getLevel().isClientSide()) {
            return;
        }
        if (event.getEntity() instanceof LivingEntity le) {
            remove(le);
        }
    }

    /**
     * 实体进入世界（换维度落地 / 区块重新加载 / 新生成）：<b>带悬赏就补登</b>。
     *
     * <p>这一条是「换维度后索引仍然一致」的关键：离开世界时被 {@link #onEntityLeaveLevel} 摘掉，
     * 进入新维度时效果还在（MobEffect 随实体 NBT 一起走），必须在这里补回去，
     * 否则占卜少女 / 网络骇客的无限范围会漏掉刚换维度的悬赏生物。</p>
     */
    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel() == null || event.getLevel().isClientSide()) {
            return;
        }
        if (event.getEntity() instanceof LivingEntity le && Bounty.has(le)) {
            add(le);
        }
    }

    /** 停服：整个索引作废（下次进服由实体加载 + 效果 NBT 重新补登）。 */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        clear();
    }
}
