package com.besson.dice_game.event;

import java.util.List;
import java.util.Random;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.combat.ArenaFreeze;
import com.besson.dice_game.combat.duel.DuelTag;
import com.besson.dice_game.card.CardDef;
import com.besson.dice_game.card.CardDefs;
import com.besson.dice_game.card.CardItem;
import com.besson.dice_game.card.EffectCards;
import com.besson.dice_game.data.RoleState;
import com.besson.dice_game.mobeffect.Marks;

/**
 * 问号地块触发的随机事件。
 *
 * <p>规则：只实装当前已有系统能支撑的部分；其余事件仅提示描述。</p>
 */
public final class TileEvents {

    /**
     * 事件随机源。
     *
     * <p>A8：由 {@code private} 放宽到包内可见，供 {@link TileEventRegistry} 的 lambda 使用
     * （RACCOON 挑目标玩家）。**必须与迁移前共用同一个实例**：换成别的源会改变掷出的
     * 随机序列，那就是改行为，不是重构。</p>
     */
    static final Random RNG = new Random();

    /** 好事件（其余都算坏事件） */
    private static final java.util.Set<Type> GOOD = java.util.EnumSet.of(
            Type.RED, Type.RUSH, Type.DIVINE, Type.DROP, Type.ANGEL, Type.BATTLE_JOY,
            // A6：秘密调查对触发者/匿行侦探是纯收益（隐身 + 发牌），走「好事件」音效
            Type.SECRET_INVEST,
            // D3（2026-11-15）：商店折扣是纯收益（之后 2 次开商店各多给 1 张效果牌 + 1 张战斗牌），
            // 原先漏登记导致播坏事件音效，与效果相反。COMPLEMENT（平等交换）是中性，不进任何集合。
            Type.SALE,
            Type.CHIP_DISCOUNT);

    public static boolean isGood(Type type) {
        return GOOD.contains(type);
    }

    public enum Type {
        RUSH("event.dice_game.rush.name", true, "event.dice_game.rush.desc"),
        POISON("event.dice_game.poison.name", true, "event.dice_game.poison.desc"),
        ANGEL("event.dice_game.angel.name", true, "event.dice_game.angel.desc"),
        QUAKE("event.dice_game.quake.name", true, "event.dice_game.quake.desc"),
        CARD_WIPE("event.dice_game.card_wipe.name", true, "event.dice_game.card_wipe.desc"),
        SALE("event.dice_game.sale.name", true, "event.dice_game.sale.desc"),
        CROWD("event.dice_game.crowd.name", true, "event.dice_game.crowd.desc"),
        DROP("event.dice_game.drop.name", true, "event.dice_game.drop.desc"),
        BATTLE_JOY("event.dice_game.battle_joy.name", true, "event.dice_game.battle_joy.desc"),
        THUNDER("event.dice_game.thunder.name", true, "event.dice_game.thunder.desc"),
        RED("event.dice_game.red.name", true, "event.dice_game.red.desc"),
        RACCOON("event.dice_game.raccoon.name", true, "event.dice_game.raccoon.desc"),
        DIVINE("event.dice_game.divine.name", true, "event.dice_game.divine.desc"),
        COMPLEMENT("event.dice_game.complement.name", true, "event.dice_game.complement.desc"),
        // 秘密调查只保留阶段一（2026-11-11：阶段二/三与「真相揭露」作废）
        // 2026-11-14 A6：阶段一正式实装，称呼去掉「·阶段一」字样（用户要求）
        SECRET_INVEST("event.dice_game.secret_invest.name", true, "event.dice_game.secret_invest.desc"),
        CHIP_DISCOUNT("event.dice_game.chip_discount.name", true, "event.dice_game.chip_discount.desc"),
        COIN_BOMB("event.dice_game.coin_bomb.name", true, "event.dice_game.coin_bomb.desc");

        private final String labelKey;
        private final boolean implemented;
        private final String descKey;

        Type(String labelKey, boolean implemented, String descKey) {
            this.labelKey = labelKey;
            this.implemented = implemented;
            this.descKey = descKey;
        }

        /** 已翻译的事件名（客户端语言）。 */
        public String label() {
            return com.besson.dice_game.chip.ChipText.resolve(labelKey);
        }

        /** lang key（需要原样发送/记录时用）。 */
        public String labelKey() {
            return labelKey;
        }

        public boolean implemented() {
            return implemented;
        }

        /** 已翻译的事件说明（客户端语言）。 */
        public String desc() {
            return com.besson.dice_game.chip.ChipText.resolve(descKey);
        }

        /** lang key。 */
        public String descKey() {
            return descKey;
        }
    }

    private TileEvents() {
    }

    /** 触发一个随机事件，返回展示文本 */
    public static String trigger(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        List<ServerPlayer> all = level.getServer().getPlayerList().getPlayers();
        if (all.isEmpty()) {
            return "（无玩家）";
        }
        Type type = pick(all);
        if (!type.implemented()) {
            DiceGameMod.LOGGER.info("[事件] {}（未实装，仅提示）", type.label());
            return type.label() + "（未实装）";
        }
        // role_28 麻烦侦探 · 潜能：触发者本人突破潜能 → 事件不立刻生效，改发对应事件物品。
        // 拦截成功 = 本次「没真正 apply」，所以下面的被动钩子与播报都不走。
        if (com.besson.dice_game.data.role.TroubleDetectiveAdapter.interceptAsItem(player, type)) {
            return type.label() + "（潜能：已转为物品）";
        }
        apply(level, all, type, player);
        DiceGameMod.LOGGER.info("[事件] {}", type.label());
        // role_19 调查员 · 被动：事件真正触发后，所有装调查员卡的玩家各得一张「标记书页」。
        // 放在 apply 之后（= 确有实际触发）；无频率限制，每次触发都发。
        com.besson.dice_game.data.role.InvestigatorSkillAdapter.onTileEventTriggered(all);
        // role_28 麻烦侦探 · 被动：有玩家触发事件 → 装麻烦侦探卡者各得 3 金币（赏金加成）。
        // 同一钩子位置，只有「确已触发」（未被潜能物品化）才发。
        com.besson.dice_game.data.role.TroubleDetectiveAdapter.onEventTriggered(all);
        // 用户 2026-11-12：问号格触发要「屏幕中央大播报 + 下方显示事件名 + 聊天栏播报触发者」
        String actor = player.getName().getString();
        var banner = new com.besson.dice_game.net.TileEventBannerPayload(
                type.name().toLowerCase(java.util.Locale.ROOT), type.label(), type.desc(), actor);
        for (ServerPlayer p : all) {
            p.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    "§f" + actor + " 触发了 §e" + type.label() + "§f：" + type.desc()), false);
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(p, banner);
        }
        // #18：问号格随机事件好/坏事件原版音效广播给全服在线玩家（中性事件 COMPLEMENT 不播）
        playEventSound(all, type);
        return type.label();
    }

    /** 由事件物品触发指定事件（默认为「非事件物品触发」，保留潜能拦截语义） */
    public static void triggerType(ServerPlayer player, Type type) {
        triggerType(player, type, false);
    }

    /**
     * 由事件物品 / 主动双选触发指定事件。
     *
     * <p>{@code fromEventItem = true} 表示「玩家已主动右键使用了事件物品，就是要它生效」——
     * 此时跳过潜能拦截 {@link com.besson.dice_game.data.role.TroubleDetectiveAdapter#interceptAsItem}，
     * 否则麻烦侦探潜能下右键事件物品会「物品 → 又变物品」死循环。</p>
     *
     * <p>{@code fromEventItem = false}（主动二选一、原两参版）保持原潜能语义：仍是事件 →（潜能下）发物品。</p>
     */
    public static void triggerType(ServerPlayer player, Type type, boolean fromEventItem) {
        ServerLevel level = player.serverLevel();
        List<ServerPlayer> all = level.getServer().getPlayerList().getPlayers();
        if (type.implemented()) {
            // role_28 麻烦侦探 · 潜能：触发者本人突破潜能 → 事件不立刻生效，改发对应事件物品。
            // 拦截成功 = 本次「没真正 apply」，跳过被动金币钩子（物品形态的触发在玩家右键物品时另算）。
            // 例外：fromEventItem=true（玩家已主动右键事件物品）→ 跳过拦截，让事件立即生效。
            if (!fromEventItem
                    && com.besson.dice_game.data.role.TroubleDetectiveAdapter.interceptAsItem(player, type)) {
                return;
            }
            apply(level, all, type, player);
            DiceGameMod.LOGGER.info("[事件] {} 由物品/主动触发", type.label());
            // role_19 调查员 · 被动：同 trigger —— 仅「已实装、确有触发」时发书页。
            com.besson.dice_game.data.role.InvestigatorSkillAdapter.onTileEventTriggered(all);
            // role_28 麻烦侦探 · 被动：有玩家触发事件 → 装麻烦侦探卡者各得 3 金币（赏金加成）。
            com.besson.dice_game.data.role.TroubleDetectiveAdapter.onEventTriggered(all);
        } else {
            DiceGameMod.LOGGER.info("[事件] {}（未实装，仅播报）", type.label());
        }
        // #18：与 trigger() 统一公屏聊天播报 + 中央横幅 + 全服好/坏事件音效
        String actor = player.getName().getString();
        var banner = new com.besson.dice_game.net.TileEventBannerPayload(
                type.name().toLowerCase(java.util.Locale.ROOT), type.label(), type.desc(), actor);
        for (ServerPlayer p : all) {
            p.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    "§f" + actor + " 触发了 §e" + type.label() + "§f：" + type.desc()), false);
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(p, banner);
        }
        playEventSound(all, type);
    }

    /** 统一按事件好坏播放原版音效（好：经验升级；坏：远古守卫者诅咒；中性 COMPLEMENT 静音）。 */
    private static void playEventSound(List<ServerPlayer> targets, Type type) {
        if (targets == null || targets.isEmpty()) {
            return;
        }
        var sound = eventSoundFor(type);
        if (sound == null) {
            return;
        }
        for (ServerPlayer p : targets) {
            sendEventSound(p, sound);
        }
    }

    /** 向单个玩家播放对应事件类型的原版音效。 */
    private static void playEventSound(ServerPlayer player, Type type) {
        if (player == null) {
            return;
        }
        var sound = eventSoundFor(type);
        if (sound != null) {
            sendEventSound(player, sound);
        }
    }

    /** 根据事件类型返回原版好/坏音效；中性事件（平等交换）返回 null 不发声。 */
    @javax.annotation.Nullable
    private static net.minecraft.sounds.SoundEvent eventSoundFor(Type type) {
        if (type == null || type == Type.COMPLEMENT) {
            return null;
        }
        return isGood(type)
                ? net.minecraft.sounds.SoundEvents.PLAYER_LEVELUP
                : net.minecraft.sounds.SoundEvents.ELDER_GUARDIAN_CURSE;
    }

    private static void sendEventSound(ServerPlayer player, net.minecraft.sounds.SoundEvent sound) {
        if (player == null || player.hasDisconnected() || player.connection == null) {
            return;
        }
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound),
                net.minecraft.sounds.SoundSource.PLAYERS,
                player.getX(), player.getY(), player.getZ(),
                1f, 1f, player.serverLevel().random.nextLong()));
    }

    /**
     * 从已实装的事件里随机抽一个（未实装的只在事件物品上可用，不进随机池）。
     *
     * <p>G3：紧急救场（{@link Type#DIVINE}）带血量门控，单独处理 ——
     * 平均血量 &lt;50% 才进池；&lt;20% 时有 60% 概率直接选中它
     * （用户要求：「平均血量低于20%时触发概率在所有事件中提升至60%」）。</p>
     */
    private static Type pick(List<ServerPlayer> players) {
        java.util.List<Type> pool = new java.util.ArrayList<>();
        for (Type t : Type.values()) {
            if (!t.implemented()) {
                continue;
            }
            if (t == Type.DIVINE) {
                continue;   // DIVINE 单独处理
            }
            pool.add(t);
        }
        // 紧急救场：平均血量 <50% 才进池；<20% 时 60% 概率直接选它
        double avgRatio = averageHealthRatio(players);
        if (avgRatio < 0.20D) {
            if (RNG.nextDouble() < 0.60D) {
                return Type.DIVINE;
            }
        } else if (avgRatio < 0.50D) {
            pool.add(Type.DIVINE);
        }
        if (pool.isEmpty()) {
            return Type.RUSH;
        }
        return pool.get(RNG.nextInt(pool.size()));
    }

    /** 合法参与血量统计/平衡事件的玩家：存活、非创造、非旁观、非决斗。 */
    private static boolean isEligibleEventPlayer(ServerPlayer p) {
        return p != null && p.isAlive() && !p.isRemoved()
                && !p.isCreative() && !p.isSpectator()
                && !DuelTag.isDueling(p);
    }

    /** 全体合法玩家的平均血量比例（0~1）；没有合法玩家时按满血处理 */
    private static double averageHealthRatio(List<ServerPlayer> players) {
        if (players == null || players.isEmpty()) {
            return 1.0D;
        }
        double sum = 0.0D;
        int count = 0;
        for (ServerPlayer p : players) {
            if (!isEligibleEventPlayer(p)) {
                continue;
            }
            sum += p.getHealth() / Math.max(1.0F, p.getMaxHealth());
            count++;
        }
        return count == 0 ? 1.0D : sum / count;
    }

    /**
     * 派发事件效果。
     *
     * <p>A8：15 个 {@code case} 的 switch 已迁到 {@link TileEventRegistry}（枚举键
     * {@link java.util.EnumMap} + {@link TileEventAction} 函数接口），这里只剩一次查表。
     * 未注册的类型按「无效果」处理，与迁移前 {@code default -> { }} 语义一致。</p>
     *
     * <p>{@code type} 不传给 action —— action 自己就是为某个类型注册的，不需要再告诉它一遍。</p>
     */
    private static void apply(ServerLevel level, List<ServerPlayer> players, Type type, ServerPlayer trigger) {
        TileEventAction action = TileEventRegistry.get(type);
        if (action == null) {
            return;   // 未注册 = 无效果
        }
        action.run(level, players, trigger);
    }

    /**
     * 秘密调查（A6，2026-11-14 实装）。
     *
     * <p>用户原话：「秘密调查事件只剩一阶段实装，效果是该事件触发者和持有邦尼技能卡的玩家
     * 获得60s隐身，持有角色卡邦尼的玩家 6 米内生物施加 1 层标记 并获得1随机战斗牌
     * （不包含「爆破！」），称呼也不再加「x阶段」字样。」</p>
     *
     * <p>邦尼 = 匿行侦探 = role_25（{@link RoleState#roleIndex} 是 1 起算，故判 25）。</p>
     *
     * <p>两个主体要分清：</p>
     * <ul>
     *   <li>隐身：触发者 <b>+</b> 持有角色卡者 —— 两个来源都要给，用 Set 去重</li>
     *   <li>标记 / 发牌：只有持有角色卡者</li>
     * </ul>
     *
     * <p>A8：由 {@code private} 放宽到包内可见，供 {@link TileEventRegistry} 以方法引用
     * （{@code TileEvents::secretInvest}）登记。方法体一行未改。</p>
     */
    static void secretInvest(ServerLevel level, List<ServerPlayer> players, ServerPlayer trigger) {
        // 地块随机事件触发（非潜能的击杀路径）→ 走「默认」分支：普通只对触发者/匿行侦探生效。
        secretInvest(level, players, trigger, false);
    }

    /**
     * 匿行侦探被动② 击杀触发的「标记调查」。{@code potential} = 击杀者是否已突破潜能。
     *
     * <p>用户原话：「使用星斗伤害击杀持有悬赏的目标时触发事件『标记调查』」
     * 「潜能突破：事件『标记调查』对所有玩家生效」。</p>
     *
     * <p>触发者 = 击杀者（匿行侦探本人）。普通 → 只对匿行侦探自己生效（默认分支）；
     * 潜能 → 对所有玩家生效（{@code potential=true} 分支）。</p>
     */
    public static void triggerSecretInvestForKill(ServerPlayer killer, boolean potential) {
        if (killer == null) {
            return;
        }
        ServerLevel level = killer.serverLevel();
        List<ServerPlayer> all = level.getServer().getPlayerList().getPlayers();
        secretInvest(level, all, killer, potential);
        // 与事件物品触发同口径：给击杀者播一次好事件原版音效（标记调查是纯收益）。
        playEventSound(killer, Type.SECRET_INVEST);
    }

    /**
     * 秘密调查（A6，2026-11-14 实装；2026-11-19 加 {@code potential} 分支给 role_25 被动② 用）。
     *
     * <p>用户原话：「秘密调查事件只剩一阶段实装，效果是该事件触发者和持有邦尼技能卡的玩家
     * 获得60s隐身，持有角色卡邦尼的玩家 6 米内生物施加 1 层标记 并获得1随机战斗牌
     * （不包含「爆破！」），称呼也不再加「x阶段」字样。」</p>
     *
     * <p>邦尼 = 匿行侦探 = role_25（{@link RoleState#roleIndex} 是 1 起算，故判 25）。</p>
     *
     * <p>两个主体要分清：</p>
     * <ul>
     *   <li>隐身：触发者 <b>+</b> 持有角色卡者 —— 两个来源都要给，用 Set 去重</li>
     *   <li>标记 / 发牌：只有持有角色卡者</li>
     * </ul>
     *
     * <p><b>潜能分支（{@code potential == true}）</b>：用户 2026-11-19「事件『标记调查』对所有玩家生效」。
     * 语义 = 这次「标记调查」的效果（隐身 + 标记周围生物 + 发战斗牌）对<b>所有玩家</b>生效，
     * 不再限定「触发者 + 匿行侦探」：全服每个玩家都隐身 60s、各自 6 米内生物各 +1 标记、各得 1 张战斗牌。</p>
     *
     * <p>A8：由 {@code private} 放宽到包内可见，供 {@link TileEventRegistry} 以方法引用
     * （{@code TileEvents::secretInvest}）登记。</p>
     */
    static void secretInvest(ServerLevel level, List<ServerPlayer> players, ServerPlayer trigger,
            boolean potential) {
        if (potential) {
            // 潜能：对所有玩家生效 —— 隐身 + 6 米内生物 +1 标记 + 1 张随机战斗牌，人人有份。
            for (ServerPlayer p : players) {
                p.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 60 * 20, 0, false, false, true));
                ArenaFreeze.clearAggroAgainst(p, 64.0D);
                List<LivingEntity> nearby = p.level().getEntitiesOfClass(LivingEntity.class,
                        p.getBoundingBox().inflate(6.0D), e -> e != p && e.isAlive());
                for (LivingEntity t : nearby) {
                    Marks.add(p, t, 1);
                }
                giveRandomAttackCard(p);
            }
            DiceGameMod.LOGGER.info("[事件] 秘密调查（潜能·对所有玩家）：{} 人全部生效", players.size());
            return;
        }
        // ① 触发者 + 持有匿行侦探角色卡者 -> 60 秒隐身（Set 去重：触发者本人可能就是持有者）
        java.util.Set<ServerPlayer> invisTargets = new java.util.LinkedHashSet<>();
        if (trigger != null) {
            invisTargets.add(trigger);
        }
        for (ServerPlayer p : players) {
            if (isAnonymousDetective(p)) {
                invisTargets.add(p);
            }
        }
        for (ServerPlayer p : invisTargets) {
            p.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 60 * 20, 0, false, false, true));
            // 隐身了但怪还咬着的情况很常见：顺手清一次仇恨
            ArenaFreeze.clearAggroAgainst(p, 64.0D);
        }

        // ② + ③ 只对持有匿行侦探角色卡者生效
        for (ServerPlayer p : players) {
            if (!isAnonymousDetective(p)) {
                continue;
            }
            // 6 米内生物各加 1 层标记（排除自己）
            List<LivingEntity> nearby = p.level().getEntitiesOfClass(LivingEntity.class,
                    p.getBoundingBox().inflate(6.0D), e -> e != p && e.isAlive());
            for (LivingEntity t : nearby) {
                Marks.add(p, t, 1);
            }
            // 自己得 1 张随机战斗牌（排除「爆破！」blast）
            giveRandomAttackCard(p);
        }
        DiceGameMod.LOGGER.info("[事件] 秘密调查：隐身 {} 人", invisTargets.size());
    }

    /** 是否装备了匿行侦探角色卡（role_25，{@link RoleState#roleIndex} 1 起算） */
    private static boolean isAnonymousDetective(ServerPlayer p) {
        return RoleState.roleIndex(p) == 25;
    }

    /** 发 1 张随机战斗牌，排除「爆破！」（blast） */
    private static void giveRandomAttackCard(ServerPlayer p) {
        List<CardDef> pool = CardDefs.randomPool().stream()
                .filter(d -> d.isAttack())
                .filter(d -> !d.isBuiltin("blast"))
                .toList();
        if (pool.isEmpty()) {
            return;
        }
        CardDef pick = pool.get(p.getRandom().nextInt(pool.size()));
        EffectCards.giveCard(p, pick.id());
    }

    /**
     * 在玩家同平面 {@code radius} 格内生成一只小偷。
     *
     * <p>G3：钱包警告改为「随机玩家 5 米范围内生成 1 只小偷，重复 2 次」，
     * 半径从原来的 4~12 格固定为调用方传入值（5 米）。生成时仍在
     * {@code [1, radius]} 内随机取距离，避免每次都贴脸。</p>
     */
    static void spawnRaccoonNear(ServerLevel level, ServerPlayer target, double radius) {
        if (level == null || target == null) {
            return;
        }
        double min = Math.min(1.0D, radius);
        for (int attempt = 0; attempt < 24; attempt++) {
            double angle = RNG.nextDouble() * Math.PI * 2.0D;
            double dist = min + RNG.nextDouble() * Math.max(0.0D, radius - min);
            double x = target.getX() + Math.cos(angle) * dist;
            double z = target.getZ() + Math.sin(angle) * dist;
            double y = target.getY();                        // 同平面
            net.minecraft.core.BlockPos pos = net.minecraft.core.BlockPos.containing(x, y, z);
            if (level.isOutsideBuildHeight(pos) || level.isOutsideBuildHeight(pos.above())
                    || level.isOutsideBuildHeight(pos.below()) || !level.hasChunkAt(pos)) {
                continue;
            }
            if (!level.isEmptyBlock(pos) || !level.isEmptyBlock(pos.above())) {
                continue;
            }
            if (!level.getBlockState(pos.below()).isSolid()) {
                continue;
            }
            var raccoon = DiceGameMod.RACCOON_THIEF.get().create(level);
            if (raccoon == null) {
                return;
            }
            raccoon.moveTo(x, y, z, RNG.nextFloat() * 360.0F, 0.0F);
            level.addFreshEntity(raccoon);
            DiceGameMod.LOGGER.info("[事件] 钱包警告：在 ({}, {}, {}) 生成", (int) x, (int) y, (int) z);
            return;
        }
    }

    /** 随机给一张卡（不与「蓄力」等专属卡冲突）。A8：放宽到包内可见，供 {@link TileEventRegistry} 的 lambda 调用。 */
    static void giveRandomCard(ServerPlayer p) {
        var pool = com.besson.dice_game.card.CardDefs.randomPool();
        var def = pool.get(RNG.nextInt(pool.size()));
        var holder = DiceGameMod.cardItem(def.id());
        if (holder != null) {
            com.besson.dice_game.tile.TileEffects.give(p,
                    new ItemStack(holder.get()));
        }
    }

    /** A8：放宽到包内可见，供 {@link TileEventRegistry} 的 ANGEL 注册行以方法引用方式调用。 */
    static void heal(ServerPlayer p) {
        p.heal(4.0f);
        p.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 200, 0));
    }

    /** 取长补短：血最少的回 6，血最多的掉 6（仅统计存活且非创造/非旁观/非决斗玩家）。 */
    static void complement(List<ServerPlayer> players) {
        if (players == null || players.isEmpty()) {
            return;
        }
        ServerPlayer lowest = null;
        ServerPlayer highest = null;
        for (ServerPlayer p : players) {
            if (!isEligibleEventPlayer(p)) {
                continue;
            }
            if (lowest == null || p.getHealth() < lowest.getHealth()) {
                lowest = p;
            }
            if (highest == null || p.getHealth() > highest.getHealth()) {
                highest = p;
            }
        }
        if (lowest == null) {
            return;
        }
        lowest.heal(6.0f);
        if (highest != null && highest != lowest) {
            highest.hurt(highest.damageSources().magic(), 6.0f);
        }
    }

    /** A8：放宽到包内可见，供 {@link TileEventRegistry} 的 CARD_WIPE 注册行（TickTask 延迟回调）调用。 */
    static void removeRandomCard(ServerPlayer p) {
        var inv = p.getInventory();
        java.util.List<Integer> slots = new java.util.ArrayList<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).getItem() instanceof CardItem) {
                slots.add(i);
            }
        }
        if (slots.isEmpty()) {
            return;
        }
        inv.removeItem(slots.get(RNG.nextInt(slots.size())), 1);
        p.displayClientMessage(
                Component.translatable("notice.dice_game.card_wiped"), true);
    }

    /** 校验拥挤通道落点安全：已加载、高度合法、世界边界内、脚底为实心地面、脚与头两格无流体且无实心碰撞箱。 */
    private static boolean isCrowdSpotSafe(ServerLevel level, BlockPos surface) {
        if (level == null || surface == null) {
            return false;
        }
        BlockPos above = surface.above();
        BlockPos below = surface.below();
        if (level.isOutsideBuildHeight(surface) || level.isOutsideBuildHeight(above)
                || level.isOutsideBuildHeight(below) || !level.hasChunkAt(surface)) {
            return false;
        }
        if (surface.getY() <= level.getMinBuildHeight() + 2
                || !level.getWorldBorder().isWithinBounds(surface)) {
            return false;
        }
        if (!level.getBlockState(below).isSolid()) {
            return false;
        }
        if (!level.getFluidState(surface).isEmpty() || !level.getFluidState(above).isEmpty()) {
            return false;
        }
        var feetState = level.getBlockState(surface);
        var headState = level.getBlockState(above);
        if (!feetState.getCollisionShape(level, surface).isEmpty()
                || !headState.getCollisionShape(level, above).isEmpty()) {
            return false;
        }
        return !feetState.isSuffocating(level, surface) && !headState.isSuffocating(level, above);
    }

    /** A8：放宽到包内可见，供 {@link TileEventRegistry} 的 CROWD 队列回调调用。 */
    static void crowdTeleport(ServerLevel level, List<ServerPlayer> players) {
        if (level == null || players == null || players.isEmpty()) {
            return;
        }
        List<ServerPlayer> eligible = new java.util.ArrayList<>(players.size());
        List<ServerPlayer> anchors = new java.util.ArrayList<>(players.size());
        for (ServerPlayer p : players) {
            if (!isEligibleEventPlayer(p)) {
                continue;
            }
            eligible.add(p);
            if (p.level() == level) {
                anchors.add(p);
            }
        }
        if (eligible.isEmpty() || anchors.isEmpty()) {
            return;
        }
        ServerPlayer anchor = anchors.get(RNG.nextInt(anchors.size()));
        for (int attempt = 0; attempt < 64; attempt++) {
            // D4（2026-11-15）：文案写「50 格内」，原先 ±100 是文案的 2 倍，用户裁定改代码对齐文案。
            int dx = RNG.nextInt(101) - 50;
            int dz = RNG.nextInt(101) - 50;
            BlockPos base = new BlockPos(anchor.getBlockX() + dx, anchor.getBlockY(), anchor.getBlockZ() + dz);
            if (!level.hasChunkAt(base)) {
                continue;
            }
            BlockPos surface = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, base);
            if (!isCrowdSpotSafe(level, surface)) {
                continue;
            }
            final BlockPos targetSpot = surface.immutable();
            // 2026-11-16：落点只算这一次，所有人共用；每人各自「起 → 延迟 1 秒 → 落」。
            // 音效与决斗拦截由 TeleportQueue 统一处理，传送前再复验落点安全。
            for (ServerPlayer p : eligible) {
                com.besson.dice_game.tile.TeleportQueue.schedule(p, level,
                        targetSpot.getX() + 0.5, targetSpot.getY(), targetSpot.getZ() + 0.5,
                        p.getYRot(), p.getXRot(),
                        (sp, dest) -> isCrowdSpotSafe(dest, targetSpot), null);
            }
            return;
        }
    }

    /** 落雷点：玩家所在 x/z 的最高阻挡方块（有遮挡时劈屋顶） */
    public static net.minecraft.core.BlockPos strikePos(ServerLevel level, net.minecraft.core.BlockPos base) {
        return level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, base);
    }

    /** 统一发放：转调 {@link com.besson.dice_game.tile.TileEffects#give}（K2 加固，塞不下才掉、且立刻可捡） */
    public static void give(ServerPlayer p, ItemStack stack) {
        com.besson.dice_game.tile.TileEffects.give(p, stack);
    }
}
