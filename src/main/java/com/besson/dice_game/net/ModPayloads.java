package com.besson.dice_game.net;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import static com.besson.dice_game.DiceGameMod.MOD_ID;

/**
 * 客户端 ↔ 服务端 的全部网络包注册。
 *
 * <p>从 {@code DiceGameMod} 里整块搬出来的：那个类要管方块、物品、药水、
 * 音效、数据组件、技能卡，再塞三百多行网络注册就没人读得动了。这里的每一行
 * 只做一件事——把某个包挂到某个方向上，没有别的逻辑。</p>
 *
 * <p><b>加包时改这里</b>；改字段时记得把 {@link #PROTOCOL} 加一，
 * 版本不一致的客户端会被 NeoForge 直接拒绝连接，不会出现解码错乱。</p>
 */
public final class ModPayloads {

    /**
     * 协议版本：任何字段增减都必须 +1。
     *
     * <p>════════════════════════════════════════════════════════════════
     * <b>⚠ 防呆约定（改动前必读）</b><br>
     * 改动任何 {@code record} payload 的<b>字段</b>（增 / 删 / 改类型 / 调整顺序），
     * 都必须把本行 {@link #PROTOCOL} <b>+1</b>，并在本行末尾追加一条
     * {@code // vNN：<改了什么>} 说明。版本不一致时 NeoForge 会在连接握手阶段直接拒绝，
     * 不会出现「旧客户端解码错位 / 静默读错值」。<br>
     * 只改实现、不改字段（如修逻辑、改注释）不需要 +1。
     * ════════════════════════════════════════════════════════════════</p>
     */
    public static final String PROTOCOL = "58";   // v43: ArenaJudgePayload 加 attackAnimDuration  v44: 新增 ArenaAnimStartPayload  v45: ArenaJudgePayload 加 attackAnimId  v46: 新增 WorldVfxPayload  v47: ArenaChoicePayload/ArenaJudgePayload 加 koiMode + 新增 ArenaThrowStatePayload/ArenaQuickCardPayload  v48: ArenaJudgePayload 加 attackRanged + 新增 ArenaKoiActionPayload/ArenaKoiStatePayload  v49: ArenaKoiStatePayload 加 bakkaiUsed（爆回单场限用一次）  v50: 新增 RoleSelectOpenPayload（自选卡开界面）/ RoleSelectChoosePayload（自选卡确认）  v51: TargetPromptPayload 候选分片与显式范围、TargetChoosePayload 快照号与 UUID 确认（本轮未发布协议）  v52: 新增 StoreCoinPayload（银行卡存储金币）  v53: 新增词条工坊协议(AffixWorkshopOpen/Action/ResultPayload)  v54: 移除已废弃零发包的 ArenaQuickCardPayload  v55: CoinDeltaPayload 加 entityId 以全员广播头顶金币动画  v56: AffixWorkshopOpenPayload 加 mode（书店/重铸台硬门控）+ 新增合成屋协议(CardCraftOpen/Action/ResultPayload)  v57: CardCraftResultPayload 加 newCoins（合成屋消耗 1 金币并同步最新余额）  v58: ChipStatePayload 与 ChipLayerPayload 加 playerAtk/playerDef/playerHp（同步服务端真实三围）

    /** 服务端记录各玩家当前允许的词条工坊模式（由书店/重铸台/命令写入，登出与停服时清理，防客户端伪造越权操作）。 */
    private static final java.util.Map<java.util.UUID, Integer> ACTIVE_WORKSHOP_MODE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public static void setWorkshopMode(net.minecraft.server.level.ServerPlayer sp, int mode) {
        if (sp == null) {
            return;
        }
        ACTIVE_WORKSHOP_MODE.put(sp.getUUID(), mode);
    }

    public static void clearWorkshopMode(java.util.UUID playerId) {
        if (playerId != null) {
            ACTIVE_WORKSHOP_MODE.remove(playerId);
        }
    }

    public static void clearAllWorkshopModes() {
        ACTIVE_WORKSHOP_MODE.clear();
    }

    /**
     * 卡牌 id 的长度上界（伪造包阈值）。
     *
     * <p>P1-A：卡牌 id 从裸 path（≤32）变成 {@code namespace:path}。
     * 合法上界由 {@code ContentKey} 的校验决定：namespace ≤ 64 + {@code ':'} 1 + path ≤ 128 = 193。
     * 这里取 200，超过即视为伪造包丢弃。</p>
     */
    public static final int MAX_CARD_ID_LEN = 200;


    private ModPayloads() {
    }

    /** 写操作 C2S 统一前置校验：非移除、存活、非旁观、非决斗中（不拦截只读打开界面/查询）。 */
    private static boolean canMutateOutOfDuel(net.minecraft.server.level.ServerPlayer sp) {
        return sp != null && !sp.isRemoved() && sp.isAlive()
                && !sp.isSpectator()
                && !com.besson.dice_game.combat.duel.DuelTag.isDueling(sp);
    }

    /** 给玩家发一条界面提示 */
    static void sendMsg(net.minecraft.server.level.ServerPlayer sp, String text, int color) {
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp,
                new com.besson.dice_game.net.NoticePayload(text, color));
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar(PROTOCOL);
        registerRoleAndCrossroad(registrar);
        registerArenaSession(registrar);
        registerShop(registrar);
        registerArenaShow(registrar);
        registerDiceFx(registrar);
        registerTarget(registrar);
        registerChips(registrar);
        registerChipTools(registrar);
        registerCardFx(registrar);
        registerCoinSfx(registrar);
        registerDuelState(registrar);
        registerTileEvents(registrar);
        registerMountInput(registrar);
        registerAffixWorkshop(registrar);
        registerCardCraft(registrar);
    }

    /**
     * role_17 青春少女坐骑：客户端每 tick 上报 WASD 输入（协议 v39）。
     *
     * <p>Bug 2 修复：服务端的 {@code ServerPlayer.zza/xxa} 不能可靠反映客户端按键，故自建此包。
     * 客户端只在骑乘 {@code YouthMountEntity} 时发；服务端把值 clamp 后写进骑手所骑坐骑实体
     * （{@code YouthMountEntity#setMountInput}），物理只读该字段。</p>
     */
    private static void registerMountInput(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToServer(
                com.besson.dice_game.net.MountInputPayload.TYPE,
                com.besson.dice_game.net.MountInputPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        if (sp.getVehicle()
                                instanceof com.besson.dice_game.entity.YouthMountEntity mount
                                && mount.getControllingPassenger() == sp) {
                            float forward = Float.isFinite(payload.forward()) ? payload.forward() : 0.0F;
                            float strafe = Float.isFinite(payload.strafe()) ? payload.strafe() : 0.0F;
                            mount.setMountInput(forward, strafe);
                        }
                    }
                }));
    }

    /** 问号格事件播报（屏幕中央弹出事件卡 + 下方事件名） */
    private static void registerTileEvents(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToClient(
                TileEventBannerPayload.TYPE,
                TileEventBannerPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.tile.TileEventBanner.show(payload);
                    }
                }));
    }

    /** 决斗状态同步（E6 之后的 HUD 修正：冷却与「决斗中」由服务端权威给出） */
    private static void registerDuelState(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        // ★ 2026-11-23（用户要求 2/3）：客户端 ATTACK+0.5s 请求开始攻击动画（服务端据此挂招式效果）
        registrar.playToServer(
                com.besson.dice_game.net.ArenaAnimStartPayload.TYPE,
                com.besson.dice_game.net.ArenaAnimStartPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.ArenaBattles
                                .requestAttackAnim(sp, payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ArenaStateRequestPayload.TYPE,
                com.besson.dice_game.net.ArenaStateRequestPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.CombatServerHandler.handleStateRequest(sp, payload);
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ArenaTargetStatePayload.TYPE,
                com.besson.dice_game.net.ArenaTargetStatePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.combat.ArenaClientState.put(
                                payload.targetId(), payload.remainTicks(),
                                payload.dueling(), payload.selfBusy(), payload.pvpBlocked(),
                                payload.ineligible());
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.WorldVfxPayload.TYPE,
                com.besson.dice_game.net.WorldVfxPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.combat.DuelRingRenderer.handlePayload(payload);
                    }
                }));
    }

    /** 金币余额同步与增减音效 */
    private static void registerCoinSfx(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToClient(
                com.besson.dice_game.net.CoinStatePayload.TYPE,
                com.besson.dice_game.net.CoinStatePayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ClientPayloadHandlers.handleCoinState(payload);
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.CoinDeltaPayload.TYPE,
                com.besson.dice_game.net.CoinDeltaPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.CoinSfxClient.onDelta(payload.entityId(), payload.delta());
                    }
                }));
    }

    /** 筹码装配：C 键请求打开界面 + 界面动作 + 状态回包（§113） */
    private static void registerChips(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToServer(
                com.besson.dice_game.net.ChipOpenPayload.TYPE,
                com.besson.dice_game.net.ChipOpenPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.chip.ChipLoadout.open(sp);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ChipActionPayload.TYPE,
                com.besson.dice_game.net.ChipActionPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer sp
                            && canMutateOutOfDuel(sp)) {
                        com.besson.dice_game.net.ChipActionPayload.handle(sp, payload);
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ChipStatePayload.TYPE,
                com.besson.dice_game.net.ChipStatePayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.chip.ChipClientState.apply(payload);
                        if (payload.open()) {
                            com.besson.dice_game.client.chip.ChipScreens.open();
                        }
                    }
                }));
        // 筹码层数 / 方块值（协议 v23）
        registrar.playToClient(
                com.besson.dice_game.net.ChipLayerPayload.TYPE,
                com.besson.dice_game.net.ChipLayerPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.chip.LayerClientState.apply(payload);
                    }
                }));
        // 单条筹码冷却（协议 v32）
        registrar.playToClient(
                com.besson.dice_game.net.ChipCooldownPayload.TYPE,
                com.besson.dice_game.net.ChipCooldownPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.chip.ChipCooldownClient.apply(payload);
                    }
                }));
        // 筹码层数角标（协议 v33）
        registrar.playToClient(
                com.besson.dice_game.net.ChipStackPayload.TYPE,
                com.besson.dice_game.net.ChipStackPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.chip.ChipStackClient.apply(payload);
                    }
                }));
        // §135 技能卡装备
        registrar.playToClient(
                com.besson.dice_game.net.RoleScreenOpenPayload.TYPE,
                com.besson.dice_game.net.RoleScreenOpenPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.chip.ChipScreens.openRole(
                                true, payload.pending(), payload.level(), payload.potential());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.RoleSkillPayload.TYPE,
                com.besson.dice_game.net.RoleSkillPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        if (payload.sub()) {
                            com.besson.dice_game.combat.RoleSkills.useSub(sp);
                        } else {
                            com.besson.dice_game.combat.RoleSkills.use(sp);
                        }
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.SkillCdPayload.TYPE,
                com.besson.dice_game.net.SkillCdPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.skill.SkillClientState.apply(
                                payload.remain(), payload.total(),
                                payload.durRemain(), payload.durTotal(),
                                payload.subRemain(), payload.subTotal());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.RoleCardEquipPayload.TYPE,
                com.besson.dice_game.net.RoleCardEquipPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer sp
                            && canMutateOutOfDuel(sp)) {
                        com.besson.dice_game.data.RoleEquip.equipByIndex(sp, payload.index());
                        com.besson.dice_game.chip.ChipLoadout.sync(sp);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.RoleCardUnequipPayload.TYPE,
                com.besson.dice_game.net.RoleCardUnequipPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer sp
                            && canMutateOutOfDuel(sp)) {
                        com.besson.dice_game.data.RoleEquip.unequip(sp);
                        com.besson.dice_game.chip.ChipLoadout.sync(sp);
                    }
                }));
    }

    private static void registerCardFx(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToClient(
                com.besson.dice_game.net.CardFxPayload.TYPE,
                com.besson.dice_game.net.CardFxPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.cardfx.CardFx.show(payload.cardId());
                    }
                }));
    }

    /** 选目标：服务端发候选快照分片，客户端回快照号与目标 UUID（见 combat.TargetSessions）。 */
    private static void registerTarget(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToServer(
                com.besson.dice_game.net.TargetChoosePayload.TYPE,
                com.besson.dice_game.net.TargetChoosePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.TargetSessions.choose(sp, payload);
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.TargetPromptPayload.TYPE,
                com.besson.dice_game.net.TargetPromptPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ClientPayloadHandlers.handleTargetPrompt(payload);
                    }
                }));
    }

    /** 技能卡相关（契约/解锁/升级/皮肤/提示）+ 岔路界面 */
    private static void registerRoleAndCrossroad(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {




        // 自选卡：服务端让客户端开界面 / 客户端把选中的技能卡编号送回（协议 v50）
        registrar.playToClient(
                com.besson.dice_game.net.RoleSelectOpenPayload.TYPE,
                com.besson.dice_game.net.RoleSelectOpenPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.target.RoleSelectScreen.open(payload.count());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.RoleSelectChoosePayload.TYPE,
                com.besson.dice_game.net.RoleSelectChoosePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp
                            && canMutateOutOfDuel(sp)) {
                        com.besson.dice_game.data.RoleSelectCards.redeem(sp, payload.index());
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ChineseGirlBurstPayload.TYPE,
                com.besson.dice_game.net.ChineseGirlBurstPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ClientPayloadHandlers.handleChineseGirlBurst(payload);
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.NoticePayload.TYPE,
                com.besson.dice_game.net.NoticePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ClientPayloadHandlers.showNotice(payload);
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.tile.CrossroadPayload.TYPE,
                com.besson.dice_game.tile.CrossroadPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.tile.CrossroadScreen.open(payload.data());
                    }
                }));
    }

    /** 星斗场开战与出牌/骰点/抉择 */
    private static void registerArenaSession(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToServer(
                com.besson.dice_game.net.CombatEngagePayload.TYPE,
                com.besson.dice_game.net.CombatEngagePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.CombatServerHandler.handle(sp, payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.tile.TileStepAckPayload.TYPE,
                com.besson.dice_game.tile.TileStepAckPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.tile.TileApplyQueue.ack(sp, payload.stepId());
                        com.besson.dice_game.tile.CrossroadSession.next(sp, payload.stepId());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.tile.CrossroadPickPayload.TYPE,
                com.besson.dice_game.tile.CrossroadPickPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        // 事件二选一（麻烦侦探主动）与普通岔路共用同一个回包，服务端按会话分流：
                        // 事件会话优先，否则走岔路；两者互不干扰（不会把「没在等的岔路」顶掉）。
                        if (com.besson.dice_game.tile.CrossroadSession.hasEventPick(sp)) {
                            com.besson.dice_game.tile.CrossroadSession.pickEvent(sp, payload.index());
                        } else {
                            com.besson.dice_game.tile.CrossroadSession.pick(sp, payload.index());
                        }
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.tile.TileResultPayload.TYPE,
                com.besson.dice_game.tile.TileResultPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.tile.TileResultOverlay.show(
                                payload.text(), payload.effects(), payload.sequential(), payload.stepId());
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ArenaPanelPayload.TYPE,
                com.besson.dice_game.net.ArenaPanelPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ArenaScreen.applyPanel(payload);
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ArenaEnergyPayload.TYPE,
                com.besson.dice_game.net.ArenaEnergyPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ArenaScreen.applyEnergy(
                                payload.sid(), payload.seq(),
                                payload.atkUsed(), payload.atkMax(),
                                payload.defUsed(), payload.defMax());
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ArenaOpenPayload.TYPE,
                com.besson.dice_game.net.ArenaOpenPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ArenaScreen.openFromServer(payload);
                    }
                }));
        // 阶段三：网络骇客「科幻显示屏」HUD 指令（过渡 + 稳态 + 关闭）
        registrar.playToClient(
                com.besson.dice_game.net.NetHackerFxPayload.TYPE,
                com.besson.dice_game.net.NetHackerFxPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.arena.NetHackerFrameHud.onPayload(payload);
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ArenaClosePayload.TYPE,
                com.besson.dice_game.net.ArenaClosePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ArenaScreen.closeFromServer(payload.sid(),
                                payload.reason());
                        // 阶段三：决斗结束 → 顺手清掉网络骇客显示屏，避免界面残留
                        com.besson.dice_game.client.arena.NetHackerFrameHud.stop(payload.sid());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ArenaPlayCardPayload.TYPE,
                com.besson.dice_game.net.ArenaPlayCardPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    // P1-A：cardId 从裸 path 变成完整 "namespace:path"，长度上限必须放宽。
                    // 合法上界由 ContentKey 决定：namespace ≤ 64 + ':' + path ≤ 128 = 193。
                    // 取 200 作伪造包阈值（旧值 32 会把所有附属卡判成伪造包直接丢弃）。
                    if (payload.cardId().length() > MAX_CARD_ID_LEN) {
                        return;   // 超长一律当伪造包
                    }
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.ArenaBattles.playCard(sp, payload.sid(),
                                payload.cardId());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ArenaConfirmPayload.TYPE,
                com.besson.dice_game.net.ArenaConfirmPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.ArenaBattles.confirm(sp, payload.sid());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ArenaHitPayload.TYPE,
                com.besson.dice_game.net.ArenaHitPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.ArenaBattles.onHit(sp, payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ArenaChoicePayload.TYPE,
                com.besson.dice_game.net.ArenaChoicePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.ArenaBattles.choose(sp, payload.sid(),
                                payload.defense(), payload.koiMode());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ArenaThrowStatePayload.TYPE,
                com.besson.dice_game.net.ArenaThrowStatePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.ArenaBattles.setThrowState(sp, payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ArenaKoiActionPayload.TYPE,
                com.besson.dice_game.net.ArenaKoiActionPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.ArenaBattles.koiAction(sp, payload.sid(),
                                payload.action());
                    }
                }));
    }

    /** 筹码商店 + 卡牌商店 */
    private static void registerShop(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToClient(
                com.besson.dice_game.net.ChipShopPayload.TYPE,
                com.besson.dice_game.net.ChipShopPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.shop.ChipShopScreen.openFromServer(payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ChipShopPurchasePayload.TYPE,
                com.besson.dice_game.net.ChipShopPurchasePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.shop.ChipShopManager.purchase(sp);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ChipShopBuyPayload.TYPE,
                com.besson.dice_game.net.ChipShopBuyPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.shop.ChipShopManager.choose(sp, payload.index());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ChipShopRerollPayload.TYPE,
                com.besson.dice_game.net.ChipShopRerollPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.shop.ChipShopManager.reroll(sp);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ChipShopShieldPayload.TYPE,
                com.besson.dice_game.net.ChipShopShieldPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.shop.ChipShopManager.shield(sp, payload.ordinal());
                    }
                }));
        // §134 崩溃修复：服务端让客户端关界面必须用独立的 S2C 包
        // （以前拿 C2S 的 ChipShopClosePayload 往客户端发，编码直接抛异常把连接踢了）
        registrar.playToClient(
                com.besson.dice_game.net.ShopClosedPayload.TYPE,
                com.besson.dice_game.net.ShopClosedPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.shop.ChipShopScreen.closeFromServer();
                    }
                }));
        // §91：筹码商店关界面 → 作废会话，否则地块链会「等界面」卡到 45 秒会话过期
        registrar.playToServer(
                com.besson.dice_game.net.ChipShopClosePayload.TYPE,
                com.besson.dice_game.net.ChipShopClosePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.shop.ChipShopManager.close(sp);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.TransferInfoRequestPayload.TYPE,
                com.besson.dice_game.net.TransferInfoRequestPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.shop.ShopManager.sendTransferInfo(sp);
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.TransferInfoPayload.TYPE,
                com.besson.dice_game.net.TransferInfoPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.shop.TransferScreen.onInfo(payload.lines());
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ShopOpenPayload.TYPE,
                com.besson.dice_game.net.ShopOpenPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.shop.ShopScreen.openFromServer(payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ShopBuyPayload.TYPE,
                com.besson.dice_game.net.ShopBuyPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.shop.ShopManager.buy(sp, payload.sessionId(), payload.slot());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ShopClosePayload.TYPE,
                com.besson.dice_game.net.ShopClosePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.shop.ShopManager.close(sp);
                    }
                }));
        // §128 转账：每次进店一次（手续费 2026-11-21 已下线）
        registrar.playToServer(
                com.besson.dice_game.net.TransferPayload.TYPE,
                com.besson.dice_game.net.TransferPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.shop.ShopManager.transfer(
                                sp, payload.target(), payload.amount());
                    }
                }));
        // 银行卡存储：装备 gen_bank_card 筹码在转账界面将金币存入银行卡物品（协议 v52）
        registrar.playToServer(
                com.besson.dice_game.net.StoreCoinPayload.TYPE,
                com.besson.dice_game.net.StoreCoinPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.shop.ShopManager.storeToBankCard(sp, payload.amount());
                    }
                }));
        // §128 抽奖格：打开 / 购买 / 关闭
        registrar.playToClient(
                com.besson.dice_game.net.LotteryOpenPayload.TYPE,
                com.besson.dice_game.net.LotteryOpenPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.tile.LotteryScreen.show(payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.LotteryBuyPayload.TYPE,
                com.besson.dice_game.net.LotteryBuyPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.lottery.Lottery.buy(sp, payload.count());
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.LotteryClosePayload.TYPE,
                com.besson.dice_game.net.LotteryClosePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.lottery.Lottery.close(sp);
                    }
                }));
    }

    /** 星斗场演出与结算（牌表/掷骰/判定/下一轮/结束） */
    private static void registerArenaShow(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToClient(ArenaChasePayload.TYPE, ArenaChasePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist == net.neoforged.api.distmarker.Dist.CLIENT)
                        com.besson.dice_game.client.ArenaScreen.sessionPursuit(payload);
                }));

        registrar.playToClient(ArenaRoundFlowPayload.TYPE, ArenaRoundFlowPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist == net.neoforged.api.distmarker.Dist.CLIENT)
                        com.besson.dice_game.client.ArenaScreen.sessionRoundFlow(payload);
                }));

        registrar.playToClient(ArenaThrowAckPayload.TYPE, ArenaThrowAckPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist == net.neoforged.api.distmarker.Dist.CLIENT)
                        com.besson.dice_game.client.ArenaScreen.sessionThrowAck(payload);
                }));

        registrar.playToClient(
                com.besson.dice_game.net.ArenaCardsPayload.TYPE,
                com.besson.dice_game.net.ArenaCardsPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ArenaScreen.sessionCards(
                                payload.sid(), payload.seq(), payload.atkMin(), payload.atkMax(),
                                payload.defMin(), payload.defMax());
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ArenaRollPayload.TYPE,
                com.besson.dice_game.net.ArenaRollPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ArenaScreen.sessionRoll(
                                payload.sid(), payload.seq(), payload.atkDice(), payload.rolls(),
                                payload.choiceDeadlineTick(), payload.idlePenaltyStacks());
                    }
                }));
        // v34：加速机制改了截止时间后必须重发，客户端倒计时才跟得上服务端判定
        registrar.playToClient(
                com.besson.dice_game.net.ArenaTimingPayload.TYPE,
                com.besson.dice_game.net.ArenaTimingPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ArenaScreen.sessionTiming(
                                payload.sid(), payload.seq(), payload.confirmDeadlineTick(),
                                payload.choiceDeadlineTick(), payload.idlePenaltyStacks());
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ArenaJudgePayload.TYPE,
                com.besson.dice_game.net.ArenaJudgePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ArenaScreen.sessionJudge(payload);
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.ArenaKoiStatePayload.TYPE,
                com.besson.dice_game.net.ArenaKoiStatePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ArenaScreen.sessionKoiState(payload);
                    }
                }));
        // v37：伤害落地之后的真实血量与真实伤害（ArenaJudgePayload 的 defHpAfter 只是预测）
        registrar.playToClient(
                com.besson.dice_game.net.ArenaVitalsPayload.TYPE,
                com.besson.dice_game.net.ArenaVitalsPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.ArenaScreen.sessionVitals(payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ArenaRoundPayload.TYPE,
                com.besson.dice_game.net.ArenaRoundPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.ArenaBattles.startRound(sp, payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ArenaCancelPayload.TYPE,
                com.besson.dice_game.net.ArenaCancelPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.combat.ArenaBattles.cancel(sp, payload);
                    }
                }));
    }

    /** 筹码类工具动作（工作台：界面内右键打开工作台） */
    private static void registerChipTools(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToServer(
                com.besson.dice_game.net.QuickBenchPayload.TYPE,
                com.besson.dice_game.net.QuickBenchPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.chip.ChipBench.open(sp);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.AirJumpPayload.TYPE,
                com.besson.dice_game.net.AirJumpPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.chip.ChipAirJump.jump(sp);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.ElytraStartPayload.TYPE,
                com.besson.dice_game.net.ElytraStartPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        com.besson.dice_game.chip.ChipElytra.begin(sp);
                    }
                }));
        // 图腾演出（粒子 + 音效 + 浮动物品动画），物品由服务端指定
        registrar.playToClient(
                com.besson.dice_game.net.TotemFxPayload.TYPE,
                com.besson.dice_game.net.TotemFxPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.chip.TotemFxClient.apply(payload);
                    }
                }));
    }

    /** 骰子演出 */
    private static void registerDiceFx(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToClient(
                com.besson.dice_game.dice.DiceRollPayload.TYPE,
                com.besson.dice_game.dice.DiceRollPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.dice.DiceRollAnimation.begin(
                                payload.value(), payload.second(), payload.diceStack());
                    }
                }));
    }

    /** 词条工坊（协议 v53）：打开界面 / 锻造精炼动作 / 结果回包 */
    private static void registerAffixWorkshop(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToClient(
                com.besson.dice_game.net.AffixWorkshopOpenPayload.TYPE,
                com.besson.dice_game.net.AffixWorkshopOpenPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.affix.AffixWorkshopScreen.openFromServer(payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.AffixWorkshopActionPayload.TYPE,
                com.besson.dice_game.net.AffixWorkshopActionPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (!(context.player() instanceof net.minecraft.server.level.ServerPlayer sp)) {
                        return;
                    }
                    if (!canMutateOutOfDuel(sp)) {
                        if (!sp.isRemoved()) {
                            String msg = com.besson.dice_game.combat.duel.DuelTag.isDueling(sp)
                                    ? "决斗中无法操作词条工坊"
                                    : "当前状态无法操作词条工坊";
                            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp,
                                    new AffixWorkshopResultPayload(
                                            false, msg,
                                            com.besson.dice_game.data.Coins.get(sp), false));
                        }
                        return;
                    }
                    Integer activeMode = ACTIVE_WORKSHOP_MODE.get(sp.getUUID());
                    if (activeMode == null) {
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp,
                                new AffixWorkshopResultPayload(
                                        false, "请先通过书店或重铸台打开界面",
                                        com.besson.dice_game.data.Coins.get(sp), false));
                        return;
                    }
                    int mode = activeMode;
                    int op = payload.op();
                    if (mode == AffixWorkshopOpenPayload.MODE_BOOKSTORE
                            && op != AffixWorkshopActionPayload.OP_ATTACH) {
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp,
                                new AffixWorkshopResultPayload(
                                        false, "书店仅支持附加词条",
                                        com.besson.dice_game.data.Coins.get(sp), false));
                        return;
                    }
                    if (mode == AffixWorkshopOpenPayload.MODE_REFORGE
                            && op != AffixWorkshopActionPayload.OP_REROLL
                            && op != AffixWorkshopActionPayload.OP_TOGGLE_LOCK) {
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp,
                                new AffixWorkshopResultPayload(
                                        false, "重铸台仅支持锁定与刷新词条",
                                        com.besson.dice_game.data.Coins.get(sp), false));
                        return;
                    }
                    // 书店与重铸台暂不启用倾向材料，服务端强制置空防止客户端伪造
                    String effectiveMaterialId = (mode == AffixWorkshopOpenPayload.MODE_BOOKSTORE
                            || mode == AffixWorkshopOpenPayload.MODE_REFORGE)
                            ? ""
                            : payload.materialId();
                    com.besson.dice_game.affix.AffixRoller.OpResult result = switch (op) {
                        case AffixWorkshopActionPayload.OP_ATTACH ->
                                com.besson.dice_game.affix.AffixRoller.attach(
                                        sp, payload.targetSlot(), effectiveMaterialId);
                        case AffixWorkshopActionPayload.OP_REROLL ->
                                com.besson.dice_game.affix.AffixRoller.reroll(
                                        sp, payload.targetSlot(), effectiveMaterialId);
                        case AffixWorkshopActionPayload.OP_TOGGLE_LOCK ->
                                com.besson.dice_game.affix.AffixRoller.toggleLock(
                                        sp, payload.targetSlot(), payload.entryIndex());
                        case AffixWorkshopActionPayload.OP_REFINE_AFFIX ->
                                com.besson.dice_game.affix.AffixRoller.refineAffix(
                                        sp, payload.targetSlot(), payload.entryIndex());
                        case AffixWorkshopActionPayload.OP_UNLOCK_SLOT ->
                                com.besson.dice_game.affix.AffixRoller.unlockSlot(
                                        sp, payload.targetSlot());
                        case AffixWorkshopActionPayload.OP_REFINE_CHIP ->
                                com.besson.dice_game.affix.ChipRefineService.execute(
                                        sp, payload.targetSlot(), payload.feederSlots(), payload.insured());
                        default -> new com.besson.dice_game.affix.AffixRoller.OpResult(
                                false, "未知工坊操作",
                                com.besson.dice_game.data.Coins.get(sp), false);
                    };
                    if (result != null) {
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp,
                                new AffixWorkshopResultPayload(
                                        result.ok(),
                                        result.message() == null ? "" : result.message(),
                                        result.newCoins(),
                                        result.highlightSuccess()));
                    }
                }));
        registrar.playToClient(
                com.besson.dice_game.net.AffixWorkshopResultPayload.TYPE,
                com.besson.dice_game.net.AffixWorkshopResultPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.affix.AffixWorkshopScreen.onServerResult(payload);
                    }
                }));
    }

    /** 合成屋卡牌制作（协议 v56）：打开界面 / 制作请求 / 制作结果回包 */
    private static void registerCardCraft(
            net.neoforged.neoforge.network.registration.PayloadRegistrar registrar) {
        registrar.playToClient(
                com.besson.dice_game.net.CardCraftOpenPayload.TYPE,
                com.besson.dice_game.net.CardCraftOpenPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.card.CardCraftScreen.openFromServer(payload);
                    }
                }));
        registrar.playToServer(
                com.besson.dice_game.net.CardCraftActionPayload.TYPE,
                com.besson.dice_game.net.CardCraftActionPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (!(context.player() instanceof net.minecraft.server.level.ServerPlayer sp)) {
                        return;
                    }
                    CardCraftResultPayload res;
                    if (!canMutateOutOfDuel(sp)) {
                        if (sp.isRemoved()) {
                            return;
                        }
                        String msg = com.besson.dice_game.combat.duel.DuelTag.isDueling(sp)
                                ? "决斗中无法使用合成屋"
                                : "当前状态无法使用合成屋";
                        res = new CardCraftResultPayload(false, msg, payload.cardId(),
                                com.besson.dice_game.data.Coins.get(sp));
                    } else {
                        res = com.besson.dice_game.card.CardCraftService.craft(sp, payload.cardId());
                    }
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(sp, res);
                }));
        registrar.playToClient(
                com.besson.dice_game.net.CardCraftResultPayload.TYPE,
                com.besson.dice_game.net.CardCraftResultPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (net.neoforged.fml.loading.FMLEnvironment.dist
                            == net.neoforged.api.distmarker.Dist.CLIENT) {
                        com.besson.dice_game.client.card.CardCraftScreen.onServerResult(payload);
                    }
                }));
    }
}
