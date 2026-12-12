package com.besson.dice_game.client.target;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.lwjgl.glfw.GLFW;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.client.UiSound;
import com.besson.dice_game.client.ClientPayloadHandlers;
import com.besson.dice_game.client.render.ScreenChromeRenderer;
import com.besson.dice_game.net.TargetChoosePayload;
import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/**
 * 选目标界面（<b>平面视图</b>：顶部横向卡片列表 + 中部平面图雷达，同屏显示、双向联动）。
 *
 * <ul>
 *   <li>列表在屏幕上方，水平横排一体竖卡片，按<b>离自己由近到远</b>排序，卡片右上角显示整数米 {@code 12m}；</li>
 *   <li>平面图在屏幕中部，正方形雷达（自适应窗口尺寸与 GUI Scale，永不与列表 / 底部按钮重叠）；</li>
 *   <li>悬停任一侧 → 另一侧同步高亮；点击任一侧 → 两侧同步选中；再次点击已选中目标 / 确认按钮 / Enter 提交；</li>
 *   <li>跨维度目标排在所有同维度目标之后，卡片显示维度名（下界 / 末地）而不是错误米数；</li>
 *   <li>同维度但客户端渲染视距外的目标：用服务端下发的权威距离与坐标照样排序、显示米数、画上雷达；</li>
 *   <li>保留原列表的悬赏金边、血量、攻防、维度色、3D 模型 / 头像，以及原雷达的地形底图、滚轮缩放、拖动平移、中心朝向。</li>
 * </ul>
 *
 * <p>「拖动防误触」：列表拖动超过 4 像素、雷达拖动超过 4 像素都只当作拖动，不改变选中、更不会确认。</p>
 */
public class TargetScreen extends Screen {

    /** 拖动判定阈值（像素）：不超过此距离视为普通点击 */
    private static final double DRAG_THRESHOLD = 4.0;

    /** 服务端模拟距离（区块数），0 = 未提供，平面图回退到客户端渲染距离 */
    private static int serverViewDistance;

    public static void setServerViewDistance(int chunks) {
        serverViewDistance = Math.max(0, chunks);
    }

    public static int serverViewDistance() {
        return serverViewDistance;
    }

    // ==================================================================
    // 平面图（雷达）常量
    // ==================================================================

    /** 缩放档位：显示范围 = 加载范围 / 档位 */
    private static final int[] ZOOM = { 1, 2, 4, 8 };
    private static final int MIN_RANGE = 64;
    private static final int MAX_RANGE = 512;

    /** 头像边长（像素） */
    private static final int AVATAR = 12;
    /** 点击命中半径：头像一半再放宽 2 像素 */
    private static final int HIT = AVATAR / 2 + 2;

    /** 地形底图分辨率（像素）与纹理名 */
    private static final int TERRAIN_RES = 96;
    private static final ResourceLocation TERRAIN_TEX =
            ResourceLocation.fromNamespaceAndPath(DiceGameMod.MOD_ID, "target_map_terrain");
    private static final long TERRAIN_REFRESH_MILLIS = 1_000L;

    private static DynamicTexture terrainTex;
    private static boolean terrainRegistered;
    private double builtCenterX;
    private double builtCenterZ;
    private int builtZoom = -1;
    private double builtSpan;
    private long builtAt;

    // ==================================================================

    private final int sessionId;
    private final long snapshotId;
    private final boolean allowCrossDimension;
    private final String title;
    private final String source;
    private final boolean roleSource;

    private final List<Entry> entries = new ArrayList<>();
    /** 跨维度 / 视距外实体的代理实例缓存（按 entityTypeId 缓存，避免每帧创建） */
    private final Map<String, LivingEntity> proxyCache = new HashMap<>();
    /** 每帧记录的 UUID → 雷达屏幕坐标，entityId 仅作为渲染提示。 */
    private final Map<UUID, int[]> radarPos = new HashMap<>();

    private final com.besson.dice_game.client.shop.ShopCountdown countdown =
            new com.besson.dice_game.client.shop.ShopCountdown();

    /** 选择身份不受列表重排、换维度或本地 entityId 重用影响。 */
    private UUID selectedUuid;
    /** 本帧列表显示顺序（entries 下标，按距离/跨维度排好） */
    private int[] order = new int[0];

    // 列表状态
    private double scrollX;

    // 平面图状态
    /** 缩放档位下标：★ 默认 ×4（{@code ZOOM[2]}），用户要求平面选择器默认放大到 4 倍。 */
    private int zoomIdx = 2;
    /** 视野中心相对玩家的偏移（格） */
    private double panX;
    private double panZ;
    /** 本帧平面图统计 */
    private int statHidden;
    private int statCross;
    private int radarHover = -1;

    // 输入状态
    private static final int REGION_NONE = 0;
    private static final int REGION_LIST = 1;
    private static final int REGION_MAP = 2;
    private int pressRegion = REGION_NONE;
    private boolean dragging;
    private double pressX;
    private double pressY;
    private double dragStartScrollX;

    private boolean done;
    /** 超出范围或未选目标时的页面内提示（不关闭窗口） */
    private String warnMsg;
    private long warnUntilMs;

    /**
     * 一条候选。
     *
     * @param serverDist 服务端下发的权威距离（整数米）；-1 = 跨维度 / 未提供
     * @param serverX    服务端下发的 X 坐标；{@link Integer#MIN_VALUE} = 未提供
     * @param serverZ    服务端下发的 Z 坐标
     */
    private record Entry(int entityId, String name, String detail,
                         int hp, int maxHp, int atk, int def,
                         String dimKey, boolean bounty, String entityTypeId, UUID uuid,
                         int serverDist, int serverX, int serverZ, int markLayers) {
    }

    public TargetScreen(TargetSnapshotAssembler.Snapshot snapshot) {
        super(Component.literal(snapshot.metadata().title()));
        this.sessionId = snapshot.sessionId();
        this.snapshotId = snapshot.snapshotId();
        this.title = snapshot.metadata().title();
        this.source = snapshot.metadata().source();
        this.allowCrossDimension = snapshot.metadata().allowCrossDimension();
        this.parse(snapshot.entries());
        this.roleSource = this.source.startsWith("role:");
    }

    /** Only complete, atomically published snapshots can open a picker. */
    public static void open(TargetSnapshotAssembler.Snapshot snapshot) {
        setServerViewDistance(snapshot.metadata().simulationDistance());
        if (snapshot.metadata().scope() == TargetSnapshotAssembler.OPTIONS) {
            TilePickScreen.open(snapshot);
        } else if (TargetConfig.effectiveView(TargetConfig.normalize(snapshot.metadata().source()))
                == TargetConfig.VIEW_GAZE) {
            GazeMode.begin(snapshot);
        } else {
            openList(snapshot);
        }
    }

    /** Also available via Tab from gaze mode, including remote and cross-dimension candidates. */
    public static void openList(TargetSnapshotAssembler.Snapshot snapshot) {
        if (!ClientPayloadHandlers.canConfirmTarget(snapshot.sessionId(), snapshot.snapshotId())) {
            return;
        }
        discardSelection();
        Minecraft.getInstance().setScreen(new TargetScreen(snapshot));
        UiSound.play(DiceGameMod.SND_UI_EVENT_IN);
    }

    /** Replacement/disconnect is not a user cancellation and must not send an old packet. */
    public static void discardSelection() {
        GazeMode.clear();
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof TargetScreen old) {
            old.done = true;
            old.selectedUuid = null;
            old.entries.clear();
            mc.setScreen(null);
        } else if (mc.screen instanceof TilePickScreen old) {
            old.discard();
            mc.setScreen(null);
        }
    }

    private void parse(String packed) {
        if (packed == null || packed.isEmpty()) {
            return;
        }
        for (String line : packed.split("\n")) {
            String[] f = line.split("\\|", -1);
            if (f.length < 2) {
                continue;
            }
            int id;
            try {
                id = Integer.parseInt(f[0].trim());
            } catch (NumberFormatException e) {
                continue;
            }
            String name = f[1];
            String detail = f.length > 2 ? f[2] : "";
            int hp = f.length > 3 ? parseInt(f[3], -1) : -1;
            int maxHp = f.length > 4 ? parseInt(f[4], -1) : -1;
            int atk = f.length > 5 ? parseInt(f[5], -1) : -1;
            int def = f.length > 6 ? parseInt(f[6], -1) : -1;
            String dimKey = f.length > 7 ? f[7] : "";
            boolean bounty = f.length > 8 && "1".equals(f[8]);
            String typeId = f.length > 9 ? f[9] : "";
            UUID uuid = f.length > 10 ? parseUuid(f[10]) : null;
            // ★ 服务端追加字段（旧服务端只有前 11 个字段，这里全部给了安全默认值）
            int sDist = f.length > 11 ? parseInt(f[11], -1) : -1;
            int sX = f.length > 12 ? parseInt(f[12], Integer.MIN_VALUE) : Integer.MIN_VALUE;
            int sZ = f.length > 13 ? parseInt(f[13], Integer.MIN_VALUE) : Integer.MIN_VALUE;
            int markLayers = f.length > 14 ? parseInt(f[14], 0) : 0;
            entries.add(new Entry(id, name, detail, hp, maxHp, atk, def, dimKey, bounty, typeId, uuid,
                    sDist, sX, sZ, markLayers));
        }
        selectedUuid = null;
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static UUID parseUuid(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    protected void renderBlurredBackground(float partialTick) {
        // 禁用模糊后处理，仅保留清晰半透明黑色底
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // 半透明黑色底（突出卡片与雷达，同时隐约可见世界）
        g.fill(0, 0, width, height, 0x80000000);
    }

    // ==================================================================
    // 几何布局：标题 / 列表（上） / 平面图（中） / 统计与缩放 / 按钮（下）
    // 各区域由同一份纵向预算顺序切分，任何窗口尺寸与 GUI Scale 都不会重叠
    // ==================================================================

    private record Layout(int listX, int listY, int listW, int listH,
                          int cardW, int cardH, int distBandH, int gap, int padX, int padY,
                          int titleY, int titleH,
                          int mapX, int mapY, int mapSide,
                          int infoY,
                          int zoomMinusX, int zoomPlusX, int zoomY, int zoomW, int zoomH,
                          int cancelX, int confirmX, int btnY, int btnW, int btnH) {
    }

    private Layout computeLayout() {
        int gap = 6;
        int padX = 6;
        int padY = 4;
        // #9：顶部列表每个目标的距离标签移至头像框正上方，留出独立 11px 高度条
        int distBandH = 11;

        // 1) 标题（裸白字 + 黑描边）
        int titleH = 11;
        int titleY = Math.max(4, Math.round(height * 0.03f));

        // 2) 顶部横向卡片列表（顶部预留 distBandH 显示距离，不越出屏幕顶边）
        int cardH = Mth.clamp(Math.round(height * 0.19f), 58, 92);
        int cardW = Mth.clamp(Math.round(cardH * 0.68f), 42, 66);
        int listH = distBandH + cardH + padY * 2;
        int listW = Mth.clamp(Math.round(width * 0.74f), 200, 560);
        int listX = (width - listW) / 2;
        int listY = titleY + titleH + 3;

        // 3) 底部按钮（#9 上移更紧凑，预留底部警告/倒计时呼吸区），右对齐列表右边界
        int btnH = Mth.clamp(Math.round(height * 0.072f), 16, 24);
        int maxBtnW = Math.max(60, (listW - 8) / 2);
        int btnW = Math.min(maxBtnW,
                Mth.clamp(Math.round(ScreenChromeRenderer.TARGET_BTN_W * (btnH / 32f)), 62, 112));
        int btnGap = 8;
        int bottomLift = Mth.clamp(Math.round(height * 0.085f), 20, 34);
        int btnY = Math.max(listY + listH + 42, height - bottomLift - btnH);
        int confirmX = listX + listW - btnW;
        int cancelX = Math.max(listX, confirmX - btnGap - btnW);

        // 4) 缩放控件（×N / - / +，随确认/取消按钮一起上移并右对齐，已删除右下角统计文案）
        int zoomH = 11;
        int zoomW = 13;
        int infoY = btnY - zoomH - 4;
        int zoomPlusX = listX + listW - zoomW;
        int zoomMinusX = zoomPlusX - zoomW - 2;

        // 5) 平面图（正方形）：夹在列表下方与缩放行上方之间，水平居中
        int mapTop = listY + listH + 6;
        int mapBottom = infoY - 5;
        int availH = Math.max(28, mapBottom - mapTop);
        int side = Math.min(availH, Math.min(Math.round(width * 0.55f), Math.round(height * 0.62f)));
        side = Math.max(28, side);
        if (side > availH) {
            side = availH;
        }
        int mapX = (width - side) / 2;
        int mapY = mapTop + Math.max(0, (availH - side) / 2);

        return new Layout(listX, listY, listW, listH, cardW, cardH, distBandH, gap, padX, padY,
                titleY, titleH, mapX, mapY, side, infoY,
                zoomMinusX, zoomPlusX, infoY, zoomW, zoomH,
                cancelX, confirmX, btnY, btnW, btnH);
    }

    private double trackContentWidth(Layout L) {
        int n = entries.size();
        if (n <= 0) {
            return 0;
        }
        return L.padX * 2.0 + n * (double) L.cardW + Math.max(0, n - 1) * (double) L.gap;
    }

    private double maxScrollX(Layout L) {
        return Math.max(0.0, trackContentWidth(L) - L.listW);
    }

    private void clampScroll(Layout L) {
        double max = maxScrollX(L);
        if (scrollX < 0.0) {
            scrollX = 0.0;
        } else if (scrollX > max) {
            scrollX = max;
        }
    }

    /** 第 pos 张卡片（按显示顺序）的左上 X 坐标：目标少时居中，超出时可平移。 */
    private int cardScreenX(Layout L, int pos) {
        double contentW = trackContentWidth(L);
        double baseStart;
        if (contentW <= L.listW) {
            baseStart = L.listX + (L.listW - contentW) * 0.5 + L.padX;
        } else {
            baseStart = L.listX + L.padX - scrollX;
        }
        return (int) Math.round(baseStart + pos * (double) (L.cardW + L.gap));
    }

    // ==================================================================
    // 距离 / 维度 / 排序
    // ==================================================================

    private Entity entityOf(Entry e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || crossDim(e)) {
            return null;
        }
        Entity hint = mc.level.getEntity(e.entityId());
        return hint != null && e.uuid().equals(hint.getUUID()) ? hint : null;
    }

    private Entry entryByUuid(UUID uuid) {
        for (Entry e : entries) {
            if (e.uuid().equals(uuid)) {
                return e;
            }
        }
        return null;
    }

    /** 是否跨维度（dimKey 为空 = 本地候选，视为同维度） */
    private boolean crossDim(Entry e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || e.dimKey() == null || e.dimKey().isEmpty()) {
            return false;
        }
        return !mc.level.dimension().location().toString().equals(e.dimKey());
    }

    /**
     * 距离（整数米）：客户端有实体就用<b>实时</b>距离，没有（渲染视距外 / 跨维度）就回退到
     * 服务端下发的权威距离。返回 -1 表示这一侧也拿不到（跨维度）。
     */
    private int distanceM(Entry e) {
        Entity ent = entityOf(e);
        LocalPlayer me = Minecraft.getInstance().player;
        if (ent != null && me != null) {
            return (int) Math.round(Math.sqrt(ent.distanceToSqr(me)));
        }
        return e.serverDist();
    }

    /** 雷达用的世界坐标（同维度）；实体不在客户端、服务端也没给坐标时返回 null */
    private double[] worldPos(Entry e) {
        Entity ent = entityOf(e);
        if (ent != null) {
            return new double[] { ent.getX(), ent.getZ() };
        }
        if (e.serverX() == Integer.MIN_VALUE || e.serverZ() == Integer.MIN_VALUE) {
            return null;
        }
        return new double[] { e.serverX(), e.serverZ() };
    }

    /** 距离标签：同维度 = 整数 m；跨维度 = 维度名（绝不显示错误米数） */
    private String distanceLabel(Entry e) {
        if (crossDim(e)) {
            return ScreenChromeRenderer.dimensionLabel(e.dimKey());
        }
        int d = distanceM(e);
        return d < 0 ? "--" : d + "m";
    }

    /**
     * 重建显示顺序：同维度按距离由近到远；跨维度一律排在后面，内部按「悬赏优先 → 名称」稳定排序。
     */
    private void rebuildOrder() {
        Integer[] idx = new Integer[entries.size()];
        for (int i = 0; i < idx.length; i++) {
            idx[i] = i;
        }
        Arrays.sort(idx, (a, b) -> compareEntries(entries.get(a), entries.get(b)));
        int[] sorted = new int[idx.length];
        for (int i = 0; i < idx.length; i++) {
            sorted[i] = idx[i];
        }
        order = sorted;
    }

    private int compareEntries(Entry a, Entry b) {
        boolean ca = crossDim(a);
        boolean cb = crossDim(b);
        if (ca != cb) {
            return ca ? 1 : -1;
        }
        if (ca) {
            if (a.bounty() != b.bounty()) {
                return a.bounty() ? -1 : 1;
            }
            return a.name().compareToIgnoreCase(b.name());
        }
        int da = distanceM(a);
        int db = distanceM(b);
        int na = da < 0 ? Integer.MAX_VALUE : da;
        int nb = db < 0 ? Integer.MAX_VALUE : db;
        if (na != nb) {
            return Integer.compare(na, nb);
        }
        return a.name().compareToIgnoreCase(b.name());
    }

    /** 某个 entry 在显示顺序里的位置（找不到返回 -1） */
    private int orderPos(int entryIdx) {
        for (int p = 0; p < order.length; p++) {
            if (order[p] == entryIdx) {
                return p;
            }
        }
        return -1;
    }

    private int entryIndexOf(UUID uuid) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).uuid().equals(uuid)) {
                return i;
            }
        }
        return -1;
    }

    // ==================================================================
    // 渲染
    // ==================================================================

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        rebuildOrder();
        Layout L = computeLayout();
        clampScroll(L);

        // 1) 平面图（中部正方形雷达）：顺带算出本帧的「范围外 / 跨维度」统计
        int listHover = cardAt(L, mouseX, mouseY);
        drawRadar(g, L, mouseX, mouseY, listHover);

        // 2) 顶部标题（裸白字 + 4 向黑描边）
        String head = (title == null || title.isEmpty()) ? "选择目标" : title;
        ScreenChromeRenderer.drawOutlinedCentered(g, font, head, width / 2, L.titleY,
                ScreenChromeRenderer.TEXT_WHITE, ScreenChromeRenderer.INK);

        // 3) 顶部横向卡片列表
        if (entries.isEmpty()) {
            ScreenChromeRenderer.drawOutlinedCentered(g, font, "范围内没有可选的目标",
                    width / 2, L.listY + L.listH / 2 - 4,
                    ScreenChromeRenderer.TEXT_BAD, ScreenChromeRenderer.INK);
        } else {
            int cardY = L.listY + L.padY + L.distBandH;
            for (int pos = 0; pos < order.length; pos++) {
                int i = order[pos];
                int cx = cardScreenX(L, pos);
                if (cx + L.cardW < L.listX - 6 || cx > L.listX + L.listW + 6) {
                    continue;
                }
                Entry e = entries.get(i);
                boolean sel = e.uuid().equals(selectedUuid);
                boolean hover = !dragging && (i == listHover || i == radarHover);
                drawTargetCard(g, L, e, cx, cardY, hover, sel);
            }
        }

        // 4) 统计行（跨维度 / 范围外）+ 缩放档位与缩放按钮
        drawInfoLine(g, L, mouseX, mouseY);

        // 5) 右对齐 1.5× 宽度扁平像素按钮：取消（蓝） + 确认（粉）
        ScreenChromeRenderer.drawButton(g, font, "取消",
                L.cancelX, L.btnY, L.btnW, L.btnH,
                mouseX, mouseY, true, ScreenChromeRenderer.BtnStyle.BLUE);
        ScreenChromeRenderer.drawButton(g, font, "确认",
                L.confirmX, L.btnY, L.btnW, L.btnH,
                mouseX, mouseY, !entries.isEmpty() && ClientPayloadHandlers.canConfirmTarget(sessionId, snapshotId),
                ScreenChromeRenderer.BtnStyle.PINK);

        // 超出选取范围 / 校验失败时的页面内红字提示（窗口保持开启，不自动关闭）
        if (warnMsg != null && System.currentTimeMillis() < warnUntilMs) {
            ScreenChromeRenderer.drawOutlinedCentered(g, font, warnMsg,
                    width / 2, L.btnY + L.btnH + 6,
                    ScreenChromeRenderer.TEXT_BAD, ScreenChromeRenderer.INK);
        }

        // 6) 屏幕最底部统一 75s 倒计时像素进度条
        if (!countdown.render(g, width, height)) {
            cancel();
        }
    }

    private void drawInfoLine(GuiGraphics g, Layout L, int mouseX, int mouseY) {
        // #9：已删除右下角统计文案，仅保留缩放档位（×N）与 - / + 缩放按钮并随底部按钮上移对齐
        String zoomLabel = "×" + ZOOM[zoomIdx];
        int zl = L.zoomMinusX - 4 - font.width(zoomLabel);
        ScreenChromeRenderer.drawOutlinedString(g, font, zoomLabel, Math.max(4, zl), L.infoY + 1,
                ScreenChromeRenderer.TEXT_MUTED, ScreenChromeRenderer.INK);
        ScreenChromeRenderer.drawButton(g, font, "-", L.zoomMinusX, L.zoomY, L.zoomW, L.zoomH,
                mouseX, mouseY, zoomIdx > 0, ScreenChromeRenderer.BtnStyle.BLUE);
        ScreenChromeRenderer.drawButton(g, font, "+", L.zoomPlusX, L.zoomY, L.zoomW, L.zoomH,
                mouseX, mouseY, zoomIdx < ZOOM.length - 1, ScreenChromeRenderer.BtnStyle.BLUE);
    }

    // ------------------------------------------------------------------ 列表卡片

    private void drawTargetCard(GuiGraphics g, Layout L, Entry e, int x, int y, boolean hover, boolean sel) {
        int w = L.cardW;
        int h = L.cardH;
        int drawY = (hover && !sel) ? y - 2 : y;
        int dimColor = ScreenChromeRenderer.dimensionColor(e.dimKey());

        // 裁剪至横排可视区域（为外绿描边预留呼吸区）
        int clipX0 = L.listX;
        int clipY0 = L.listY;
        int clipX1 = L.listX + L.listW;
        int clipY1 = L.listY + L.listH;

        g.enableScissor(clipX0, clipY0, clipX1, clipY1);

        // 选中：外侧亮绿描边（3px 粗 + 1px 间距）
        if (sel) {
            ScreenChromeRenderer.drawBorder(g, x - 4, drawY - 4, w + 8, h + 8, ScreenChromeRenderer.LIME, 3);
        }

        // 外边框（2px 维度色）+ 深色主底
        int topBg = sel ? 0xDC142C1C : (hover ? 0xD8182230 : 0xCC0A0D14);
        ScreenChromeRenderer.drawBox(g, x, drawY, w, h, topBg, dimColor, 2);

        // 下半信息区：全铺维度底色
        int infoH = Math.max(32, Math.round(h * 0.39f));
        int infoY = drawY + h - 2 - infoH;
        g.fill(x + 2, infoY, x + w - 2, drawY + h - 2, dimColor);
        g.fill(x + 2, infoY, x + w - 2, infoY + 1, 0xCC090914);

        // 上半区边界（供 3D 实体绘制与裁剪求交）
        int artX0 = x + 3;
        int artY0 = drawY + 3;
        int artX1 = x + w - 3;
        int artY1 = infoY - 1;

        g.disableScissor();

        // 3D 全身生物绘制（与视口求交裁剪，防止大型生物溢出卡片或越出视口）
        int entX0 = Math.max(clipX0, artX0);
        int entY0 = Math.max(clipY0, artY0);
        int entX1 = Math.min(clipX1, artX1);
        int entY1 = Math.min(clipY1, artY1);
        if (entX1 - entX0 >= 6 && entY1 - entY0 >= 6) {
            renderEntityPortrait(g, e, artX0, artY0, artX1, artY1, entX0, entY0, entX1, entY1);
        }

        g.enableScissor(clipX0, clipY0, clipX1, clipY1);

        // 悬赏目标：不显示「悬赏」文字，只在维度边框内侧紧贴绘制加粗深金内描边
        if (e.bounty()) {
            int bountyThick = w >= 74 ? 4 : 3;
            ScreenChromeRenderer.drawBorder(g, x + 2, drawY + 2, w - 4, h - 4,
                    ScreenChromeRenderer.BOUNTY_GOLD, bountyThick);
        }

        // #9：距离徽标移至卡片（头像框）正上方并水平居中，绝不压进头像框内部，也不越出列表顶边
        boolean cross = crossDim(e);
        String distStr = distanceLabel(e);
        int bw = Math.min(w, font.width(distStr) + 6);
        int bx = x + (w - bw) / 2;
        int by = Math.max(clipY0 + 1, drawY - L.distBandH);
        int bg = cross ? dimColor : 0xE6090914;
        g.fill(bx, by, bx + bw, by + 10, bg);
        ScreenChromeRenderer.drawBorder(g, bx, by, bw, 10, sel ? ScreenChromeRenderer.LIME : 0x667FD8FF, 1);
        ScreenChromeRenderer.drawScaledCentered(g, font, trimToWidth(distStr, Math.max(12, bw - 4)),
                bx + bw * 0.5f, by + 5f, 0.92f, cross ? 0xFF10131C : 0xFFFFFFFF, false);

        // 标记层数徽标（卡片左上角）：优先取服务端权威层数，若为 0 则兜底读客户端实体效果
        int marks = e.markLayers();
        if (marks <= 0) {
            Entity ent = entityOf(e);
            if (ent instanceof LivingEntity le) {
                var inst = le.getEffect(DiceGameMod.MARK);
                if (inst != null) {
                    marks = inst.getAmplifier() + 1;
                }
            }
        }
        if (marks > 0) {
            String markStr = "[标记×" + marks + "]";
            int mw = font.width(markStr) + 4;
            int mx = x + 3;
            int my = drawY + 3;
            g.fill(mx, my, mx + mw, my + 10, 0xE626080C);
            ScreenChromeRenderer.drawBorder(g, mx, my, mw, 10, 0xFFFF4D5A, 1);
            g.drawString(font, markStr, mx + 2, my + 1, 0xFFFF6B73, false);
        }
        // 下半区文字（紧凑卡片自适应字号，深黑清晰可读）
        int innerPad = e.bounty() ? 6 : 3;
        int textMaxW = Math.max(22, w - innerPad * 2);
        float ts = w < 62 ? 0.72f : 0.84f;
        int rawMaxW = Math.max(18, Math.round(textMaxW / ts));
        float cx = x + w * 0.5f;
        int ink = 0xFF10131C;

        String nameStr = trimToWidth(e.name(), rawMaxW);
        float lineStep = (infoH - 3f) / 4f;
        float cy = infoY + 2f + lineStep * 0.5f;
        ScreenChromeRenderer.drawScaledCentered(g, font, nameStr, cx, cy, ts, ink, false);
        cy += lineStep;

        String hpStr = e.maxHp() > 0
                ? ("♥ " + e.hp() + "/" + e.maxHp())
                : trimToWidth(e.detail(), rawMaxW);
        ScreenChromeRenderer.drawScaledCentered(g, font, hpStr, cx, cy, ts, 0xFF5A0E16, false);
        cy += lineStep;

        if (e.atk() >= 0 && e.def() >= 0) {
            ScreenChromeRenderer.drawScaledCentered(g, font, "攻" + e.atk() + " 防" + e.def(), cx, cy, ts, ink, false);
            cy += lineStep;
        }

        ScreenChromeRenderer.drawScaledCentered(g, font, ScreenChromeRenderer.dimensionLabel(e.dimKey()),
                cx, cy, ts, 0xFF1F2430, false);

        g.disableScissor();
    }

    /**
     * 在卡片上半区渲染完整全身缩放 3D 生物；跨维度或视距外时自动启用实体类型代理或玩家头像兜底。
     */
    private void renderEntityPortrait(GuiGraphics g, Entry e,
                                      int boxX0, int boxY0, int boxX1, int boxY1,
                                      int scX0, int scY0, int scX1, int scY1) {
        Minecraft mc = Minecraft.getInstance();
        LivingEntity living = null;
        Entity found = entityOf(e);
        if (found instanceof LivingEntity le) {
            living = le;
        }
        // 远距离或跨维度目标：玩家优先用 TargetAvatarRenderer.drawPlayerHead（离线自动回退默认皮肤）
        if (living == null && "minecraft:player".equals(e.entityTypeId())) {
            int headSz = Math.min(boxX1 - boxX0 - 12, boxY1 - boxY0 - 12);
            headSz = Mth.clamp(headSz, 20, 48);
            int hx = (boxX0 + boxX1 - headSz) / 2;
            int hy = (boxY0 + boxY1 - headSz) / 2;
            g.enableScissor(scX0, scY0, scX1, scY1);
            try {
                TargetAvatarRenderer.drawPlayerHead(g, null, e.uuid(), hx, hy, headSz);
            } finally {
                g.disableScissor();
            }
            return;
        }
        if (living == null) {
            living = getOrCreateProxy(e.entityTypeId());
        }
        if (living == null) {
            // 最终兜底首字徽标
            g.enableScissor(scX0, scY0, scX1, scY1);
            String ch = e.name().isEmpty() ? "?" : e.name().substring(0, 1);
            ScreenChromeRenderer.drawScaledCentered(g, font, ch,
                    (boxX0 + boxX1) * 0.5f, (boxY0 + boxY1) * 0.5f,
                    2.0f, ScreenChromeRenderer.TEXT_SOFT, true);
            g.disableScissor();
            return;
        }

        int bw = boxX1 - boxX0;
        int bh = boxY1 - boxY0;
        float entH = Math.max(0.65f, living.getBbHeight());
        float entW = Math.max(0.55f, living.getBbWidth());
        float fitDim = Math.max(entH, entW * 1.15f);
        int scale = Mth.clamp(Math.round((Math.min(bw, bh) * 0.78f) / fitDim), 10, 34);
        float yOff = entH > 2.2f ? 0.04f : 0.06f;

        try {
            InventoryScreen.renderEntityInInventoryFollowsAngle(
                    g, scX0, scY0, scX1, scY1,
                    scale, yOff, -0.32f, 0.06f, living);
        } catch (Throwable ignored) {
            // 极端模组实体渲染异常时静默兜底，不崩溃
        }
    }

    private LivingEntity getOrCreateProxy(String entityTypeId) {
        if (entityTypeId == null || entityTypeId.isEmpty() || "minecraft:player".equals(entityTypeId)) {
            return null;
        }
        if (proxyCache.containsKey(entityTypeId)) {
            return proxyCache.get(entityTypeId);
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return null;
        }
        LivingEntity created = null;
        try {
            ResourceLocation rl = ResourceLocation.tryParse(entityTypeId);
            if (rl != null && BuiltInRegistries.ENTITY_TYPE.containsKey(rl)) {
                EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(rl);
                Entity e = type.create(mc.level);
                if (e instanceof LivingEntity le) {
                    created = le;
                }
            }
        } catch (Throwable ignored) {
            created = null;
        }
        proxyCache.put(entityTypeId, created);
        return created;
    }

    private String trimToWidth(String text, int maxW) {
        if (text == null) {
            return "";
        }
        if (font.width(text) <= maxW) {
            return text;
        }
        String ell = "…";
        int ew = font.width(ell);
        return font.plainSubstrByWidth(text, Math.max(6, maxW - ew)) + ell;
    }

    // ------------------------------------------------------------------ 平面图（雷达）
    // 雷达头像绘制已迁入同包 TargetAvatarRenderer（L1 玩家 PlayerFaceRenderer / L2 60+ 原版精确 UV / L3 3D 缩略与刷怪蛋兜底）

    private void drawRadar(GuiGraphics g, Layout L, int mouseX, int mouseY, int listHover) {
        int bx = L.mapX;
        int by = L.mapY;
        int side = L.mapSide;
        radarPos.clear();
        radarHover = -1;
        statHidden = 0;
        statCross = 0;
        for (Entry e : entries) {
            if (crossDim(e)) {
                statCross++;
            }
        }

        LocalPlayer me = Minecraft.getInstance().player;
        double rangeNow = displayRange();
        if (me != null) {
            ensureTerrain(me, rangeNow);
            if (terrainTex != null) {
                double frac = Math.min(1.0, (rangeNow * 2.0) / Math.max(128.0, builtSpan));
                int srcSize = Math.max(2, (int) Math.round(TERRAIN_RES * frac));
                int srcOff = (TERRAIN_RES - srcSize) / 2;
                g.blit(TERRAIN_TEX, bx, by, side, side,
                        srcOff, srcOff, srcSize, srcSize, TERRAIN_RES, TERRAIN_RES);
                g.fill(bx, by, bx + side, by + side, 0x39000000);
            }
        } else {
            g.fill(bx, by, bx + side, by + side, 0xCC0E0E16);
        }
        drawGrid(g, bx, by, side);
        ScreenChromeRenderer.drawBorder(g, bx - 2, by - 2, side + 4, side + 4, ScreenChromeRenderer.INK, 2);
        g.renderOutline(bx, by, side, side, ScreenChromeRenderer.BLUE_HI);

        if (me == null) {
            ScreenChromeRenderer.drawOutlinedCentered(g, font, "视野加载中…",
                    bx + side / 2, by + side / 2 - 4, ScreenChromeRenderer.TEXT_MUTED, ScreenChromeRenderer.INK);
            return;
        }

        double scale = (side / 2.0 - 10.0) / Math.max(1.0, rangeNow);
        float cx = bx + side / 2f;
        float cy = by + side / 2f;

        // 自己：小三角朝上，随视野平移一起动
        int selfX = (int) Math.round(cx - panX * scale);
        int selfY = (int) Math.round(cy - panZ * scale);
        if (inside(bx, by, side, selfX, selfY, 4)) {
            drawSelf(g, selfX, selfY);
        }

        int hidden = 0;
        int bestHover = -1;
        double bestHoverDist = HIT + 1;
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            if (crossDim(e)) {
                continue;   // 跨维度目标不画在本维度雷达上（另有「跨维度 N 个」统计）
            }
            double[] pos = worldPos(e);
            if (pos == null) {
                hidden++;
                continue;
            }
            double dx = pos[0] - me.getX() - panX;
            double dz = pos[1] - me.getZ() - panZ;
            if (Math.abs(dx) > rangeNow || Math.abs(dz) > rangeNow) {
                hidden++;
                continue;
            }
            int sx = (int) Math.round(cx + dx * scale);
            int sy = (int) Math.round(cy + dz * scale);
            if (!inside(bx, by, side, sx, sy, HIT)) {
                hidden++;
                continue;
            }
            radarPos.put(e.uuid(), new int[] { sx, sy });

            boolean sel = e.uuid().equals(selectedUuid);
            boolean hover = (i == listHover) || (Math.abs(mouseX - sx) <= HIT && Math.abs(mouseY - sy) <= HIT);
            if (hover) {
                double d = Math.hypot(mouseX - sx, mouseY - sy);
                if (d <= bestHoverDist) {
                    bestHoverDist = d;
                    bestHover = i;
                }
            }
            drawAvatar(g, e, sx, sy, sel, hover);

            if (sel || hover) {
                String label = e.name() + " · " + distanceLabel(e);
                int tw = font.width(label);
                int lx = Math.min(Math.max(sx - tw / 2, bx + 2), bx + side - tw - 2);
                int ly = sy - AVATAR / 2 - 11 < by ? sy + AVATAR / 2 + 2 : sy - AVATAR / 2 - 11;
                g.fill(lx - 2, ly - 1, lx + tw + 2, ly + 9, 0xAA000000);
                g.drawString(font, label, lx, ly, 0xFFFFFFFF, false);
            }
        }
        radarHover = bestHover;
        statHidden = hidden;
    }

    /** 玩家自己：朝上的小三角 + 中心点 */
    private void drawSelf(GuiGraphics g, int x, int y) {
        g.fill(x - 1, y - 5, x + 2, y - 2, 0xFF6FD3FF);
        g.fill(x - 3, y - 3, x + 4, y, 0xFF6FD3FF);
        g.fill(x - 5, y - 1, x + 6, y + 2, 0xFF6FD3FF);
        g.fill(x - 1, y + 1, x + 2, y + 5, 0x996FD3FF);
    }

    /** 雷达头像：统一委托给 TargetAvatarRenderer（L1 玩家 / L2 60+ 原版精确脸部 UV / L3 3D 缩略与刷怪蛋兜底） */
    private void drawAvatar(GuiGraphics g, Entry e, int x, int y, boolean selected, boolean hovered) {
        int half = AVATAR / 2;
        int x0 = x - half;
        int y0 = y - half;

        if (selected || hovered) {
            g.fill(x0 - 2, y0 - 2, x0 + AVATAR + 2, y0 + AVATAR + 2, 0xCC000000);
        }

        Entity ent = entityOf(e);
        LivingEntity proxy = (ent == null && !"minecraft:player".equals(e.entityTypeId()))
                ? getOrCreateProxy(e.entityTypeId()) : null;
        TargetAvatarRenderer.drawAvatar(g, font, ent, proxy, e.entityTypeId(), e.uuid(),
                e.name(), e.dimKey(), x0, y0, AVATAR);

        int border = selected ? 0xFF55FF88 : (hovered ? 0xFFFFD24A : 0x667FD8FF);
        g.renderOutline(x0 - 1, y0 - 1, AVATAR + 2, AVATAR + 2, border);
    }

    private static boolean inside(int bx, int by, int side, int x, int y, int pad) {
        return x >= bx + pad && x <= bx + side - pad && y >= by + pad && y <= by + side - pad;
    }

    private void drawGrid(GuiGraphics g, int bx, int by, int side) {
        int lines = 8;
        for (int i = 1; i < lines; i++) {
            int p = bx + side * i / lines;
            int q = by + side * i / lines;
            g.fill(p, by, p + 1, by + side, 0x228899AA);
            g.fill(bx, q, bx + side, q + 1, 0x228899AA);
        }
    }

    /**
     * 重建地形底图（逐像素取世界表面高度 → 方块地图色 → 按高度做明暗）。
     * 只有缩放变了、视野中心挪了 4 格以上、或距上次超过 1 秒才重采一次。
     */
    private void ensureTerrain(LocalPlayer me, double range) {
        double cx = me.getX() + panX;
        double cz = me.getZ() + panZ;
        double span = Math.max(128.0, range * 2.0);
        long now = System.currentTimeMillis();
        boolean stale = terrainTex == null
                || builtZoom != zoomIdx
                || Math.abs(cx - builtCenterX) > 4.0
                || Math.abs(cz - builtCenterZ) > 4.0
                || Math.abs(span - builtSpan) > 0.5
                || now - builtAt > TERRAIN_REFRESH_MILLIS;
        if (!stale) {
            return;
        }
        builtCenterX = cx;
        builtCenterZ = cz;
        builtZoom = zoomIdx;
        builtSpan = span;
        builtAt = now;

        NativeImage img;
        if (terrainTex == null) {
            img = new NativeImage(TERRAIN_RES, TERRAIN_RES, false);
            terrainTex = new DynamicTexture(img);
            if (!terrainRegistered) {
                terrainRegistered = true;
                Minecraft.getInstance().getTextureManager().register(TERRAIN_TEX, terrainTex);
            }
        } else {
            img = terrainTex.getPixels();
        }

        double step = span / TERRAIN_RES;
        double x0 = cx - span / 2.0;
        double z0 = cz - span / 2.0;
        double meY = me.getY();
        var level = me.level();
        for (int py = 0; py < TERRAIN_RES; py++) {
            int wz = (int) Math.floor(z0 + (py + 0.5) * step);
            for (int px = 0; px < TERRAIN_RES; px++) {
                int wx = (int) Math.floor(x0 + (px + 0.5) * step);
                int h;
                BlockState st;
                try {
                    h = level.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz);
                    st = level.getBlockState(new BlockPos(wx, h - 1, wz));
                } catch (Exception e) {
                    img.setPixelRGBA(px, py, 0xFF101018);
                    continue;
                }
                MapColor mc = st.getMapColor(level, new BlockPos(wx, h - 1, wz));
                int col = mc == null ? 0xFF101018 : mc.col;
                int r = (col >> 16) & 0xFF;
                int gg = (col >> 8) & 0xFF;
                int b = col & 0xFF;
                float bright = (float) Math.max(0.65, Math.min(1.30, 1.0 + (h - meY) * 0.015));
                r = Math.min(255, (int) (r * bright));
                gg = Math.min(255, (int) (gg * bright));
                b = Math.min(255, (int) (b * bright));
                img.setPixelRGBA(px, py, (0xFF << 24) | (b << 16) | (gg << 8) | r);
            }
        }
        terrainTex.upload();
    }

    /**
     * 最大显示半径 = 服务端模拟距离 × 16 格，钳在 64~512；服务端没给就回退本地渲染距离。
     */
    private static double baseRange() {
        int chunks = serverViewDistance();
        if (chunks <= 0) {
            chunks = Minecraft.getInstance().options.renderDistance().get();
        }
        return Math.max(MIN_RANGE, Math.min(MAX_RANGE, chunks * 16));
    }

    private double displayRange() {
        return baseRange() / ZOOM[zoomIdx];
    }

    private double clampPan(double v) {
        double limit = baseRange();
        return Math.max(-limit, Math.min(limit, v));
    }

    // ==================================================================
    // 输入处理（两侧都能点选 · 悬停联动 · 拖动防误触）
    // ==================================================================

    /** 命中列表里的第几张卡片；返回 entries 下标，-1 = 未命中 */
    private int cardAt(Layout L, double mx, double my) {
        if (!ScreenChromeRenderer.hit(mx, my, L.listX, L.listY, L.listW, L.listH)) {
            return -1;
        }
        int cardY = L.listY + L.padY + L.distBandH;
        if (my < cardY || my > cardY + L.cardH) {
            return -1;
        }
        for (int pos = 0; pos < order.length; pos++) {
            int cx = cardScreenX(L, pos);
            if (mx >= cx && mx <= cx + L.cardW) {
                return order[pos];
            }
        }
        return -1;
    }

    /** 命中平面图上的哪个头像；返回 entries 下标，-1 = 未命中 */
    private int radarEntryAt(double mx, double my) {
        int best = -1;
        double bestDist = HIT + 1;
        for (Map.Entry<UUID, int[]> it : radarPos.entrySet()) {
            int[] p = it.getValue();
            double dist = Math.hypot(mx - p[0], my - p[1]);
            if (dist <= bestDist) {
                int idx = entryIndexOf(it.getKey());
                if (idx >= 0) {
                    best = idx;
                    bestDist = dist;
                }
            }
        }
        return best;
    }

    /** 让指定卡片可见（列表自动横移） */
    private void revealCard(Layout L, int entryIdx) {
        int pos = orderPos(entryIdx);
        if (pos < 0) {
            return;
        }
        double contentW = trackContentWidth(L);
        if (contentW <= L.listW) {
            scrollX = 0;
            return;
        }
        double cardLeft = L.padX + pos * (double) (L.cardW + L.gap);
        double cardRight = cardLeft + L.cardW;
        if (cardLeft - 8 < scrollX) {
            scrollX = cardLeft - 8;
        } else if (cardRight + 8 > scrollX + L.listW) {
            scrollX = cardRight + 8 - L.listW;
        }
        clampScroll(L);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 1) {
            // 右键一律无效（防止手滑把「选中」当成「确认」）
            return true;
        }
        if (button != 0) {
            return super.mouseClicked(mx, my, button);
        }
        Layout L = computeLayout();

        // 缩放按钮
        if (ScreenChromeRenderer.hit(mx, my, L.zoomMinusX, L.zoomY, L.zoomW, L.zoomH)) {
            if (zoomIdx > 0) {
                zoomIdx--;
                UiSound.click();
            }
            return true;
        }
        if (ScreenChromeRenderer.hit(mx, my, L.zoomPlusX, L.zoomY, L.zoomW, L.zoomH)) {
            if (zoomIdx < ZOOM.length - 1) {
                zoomIdx++;
                UiSound.click();
            }
            return true;
        }

        if (ScreenChromeRenderer.hit(mx, my, L.confirmX, L.btnY, L.btnW, L.btnH)) {
            confirm();
            return true;
        }
        if (ScreenChromeRenderer.hit(mx, my, L.cancelX, L.btnY, L.btnW, L.btnH)) {
            cancel();
            return true;
        }

        // 列表：按下先记状态，松开时再判「点击 or 拖动」
        if (ScreenChromeRenderer.hit(mx, my, L.listX, L.listY, L.listW, L.listH)) {
            pressRegion = REGION_LIST;
            dragging = false;
            pressX = mx;
            pressY = my;
            dragStartScrollX = scrollX;
            return true;
        }
        // 平面图：同上（拖动 = 平移视野）
        if (ScreenChromeRenderer.hit(mx, my, L.mapX, L.mapY, L.mapSide, L.mapSide)) {
            pressRegion = REGION_MAP;
            dragging = false;
            pressX = mx;
            pressY = my;
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (pressRegion == REGION_NONE || button != 0) {
            return super.mouseDragged(mx, my, button, dx, dy);
        }
        if (!dragging && Math.hypot(mx - pressX, my - pressY) > DRAG_THRESHOLD) {
            dragging = true;
        }
        if (dragging) {
            Layout L = computeLayout();
            if (pressRegion == REGION_LIST) {
                if (maxScrollX(L) > 0.5) {
                    scrollX = dragStartScrollX - (mx - pressX);
                    clampScroll(L);
                }
            } else {
                double scale = (L.mapSide / 2.0 - 10.0) / Math.max(1.0, displayRange());
                if (scale > 0.0001) {
                    panX = clampPan(panX - dx / scale);
                    panZ = clampPan(panZ - dy / scale);
                }
            }
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (pressRegion == REGION_NONE || button != 0) {
            return super.mouseReleased(mx, my, button);
        }
        int region = pressRegion;
        pressRegion = REGION_NONE;
        boolean wasDrag = dragging;
        dragging = false;
        if (!wasDrag) {
            Layout L = computeLayout();
            int idx = region == REGION_LIST ? cardAt(L, mx, my) : radarEntryAt(mx, my);
            if (idx >= 0) {
                pick(idx, L);
            }
        }
        return true;
    }

    /** 单击：未选中 → 设为选中；已选中 → 直接确认提交（两侧同规则） */
    private void pick(int entryIdx, Layout L) {
        UUID uuid = entries.get(entryIdx).uuid();
        if (uuid.equals(selectedUuid)) {
            confirm();
            return;
        }
        selectedUuid = uuid;
        revealCard(L, entryIdx);
        UiSound.click();
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sdx, double sdy) {
        Layout L = computeLayout();
        // 列表上滚 = 横滑
        if (ScreenChromeRenderer.hit(mx, my, L.listX, L.listY, L.listW, L.listH)) {
            if (maxScrollX(L) > 0.5) {
                double step = (L.cardW + L.gap) * 0.65;
                scrollX -= (sdx != 0 ? sdx : sdy) * step;
                clampScroll(L);
            }
            return true;
        }
        // 平面图上滚 = 缩放
        if (ScreenChromeRenderer.hit(mx, my, L.mapX, L.mapY, L.mapSide, L.mapSide)) {
            zoomIdx = Mth.clamp(zoomIdx + (sdy > 0 ? 1 : -1), 0, ZOOM.length - 1);
            UiSound.click();
            return true;
        }
        return super.mouseScrolled(mx, my, sdx, sdy);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            cancel();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_UP
                || keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_DOWN) {
            int step = (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_UP) ? -1 : 1;
            moveSelection(step);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            confirm();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_EQUAL || keyCode == GLFW.GLFW_KEY_KP_ADD) {
            zoomIdx = Math.min(ZOOM.length - 1, zoomIdx + 1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_MINUS || keyCode == GLFW.GLFW_KEY_KP_SUBTRACT) {
            zoomIdx = Math.max(0, zoomIdx - 1);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_0 || keyCode == GLFW.GLFW_KEY_KP_0) {
            panX = 0;
            panZ = 0;
            return true;
        }
        if (roleSource && keyCode == com.besson.dice_game.client.combat.CombatKeys.ROLE_SKILL.getKey()
                .getValue()) {
            confirm();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    /** 键盘 ↑↓←→：按显示顺序移动选中，并自动把卡片滚进可视区 */
    private void moveSelection(int dir) {
        if (order.length == 0) {
            return;
        }
        int pos = -1;
        for (int p = 0; p < order.length; p++) {
            if (entries.get(order[p]).uuid().equals(selectedUuid)) {
                pos = p;
                break;
            }
        }
        int next = pos < 0 ? 0 : Mth.clamp(pos + dir, 0, order.length - 1);
        int entryIdx = order[next];
        selectedUuid = entries.get(entryIdx).uuid();
        revealCard(computeLayout(), entryIdx);
        UiSound.click();
    }

    // ==================================================================
    // 收尾与生命周期
    // ==================================================================

    private void confirm() {
        if (done || entries.isEmpty() || !ClientPayloadHandlers.canConfirmTarget(sessionId, snapshotId)) {
            return;
        }
        Entry target = entryByUuid(selectedUuid);
        if (target == null) {
            hintNoSelection();
            return;
        }
        if (crossDim(target) && !allowCrossDimension) {
            showWarn("目标不在允许的维度，请重新选择");
            return;
        }
        // Remote entries remain selectable without a client entity. The server resolves UUID,
        // checks the precise finite sphere/current three-set scope and its private predicate.
        Entity local = entityOf(target);
        if (local != null && !local.isAlive()) {
            showWarn("目标已失效，请重新选择");
            return;
        }
        done = true;
        ClientPayloadHandlers.finishTargetSelection(sessionId, snapshotId);
        UiSound.confirm();
        com.besson.dice_game.net.ClientNet.send(
                new TargetChoosePayload(sessionId, snapshotId, target.uuid(), target.entityId(), TargetChoosePayload.VIEW_LIST));
        onClose();
    }

    private void showWarn(String msg) {
        this.warnMsg = msg;
        this.warnUntilMs = System.currentTimeMillis() + 3000L;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal(msg), true);
        }
        UiSound.cancel();
    }

    private void hintNoSelection() {
        showWarn(Component.translatable("text.dice_game.pick_target_first").getString());
    }

    private void cancel() {
        if (done) {
            return;
        }
        done = true;
        ClientPayloadHandlers.finishTargetSelection(sessionId, snapshotId);
        UiSound.cancel();
        com.besson.dice_game.net.ClientNet.send(
                new TargetChoosePayload(sessionId, snapshotId, null, -1, TargetChoosePayload.VIEW_LIST));
        onClose();
    }

    @Override
    public void onClose() {
        if (!done) {
            done = true;
            ClientPayloadHandlers.finishTargetSelection(sessionId, snapshotId);
            com.besson.dice_game.net.ClientNet.send(
                    new TargetChoosePayload(sessionId, snapshotId, null, -1, TargetChoosePayload.VIEW_LIST));
        }
        SelectorGlint.off();
        super.onClose();
    }

    @Override
    public void init() {
        super.init();
        countdown.reset();
        SelectorGlint.on();
        rebuildOrder();
    }

    @Override
    public void removed() {
        SelectorGlint.off();
        proxyCache.clear();
        radarPos.clear();
        super.removed();
    }
}
