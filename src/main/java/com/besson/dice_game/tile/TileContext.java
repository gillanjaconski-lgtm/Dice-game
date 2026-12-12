package com.besson.dice_game.tile;

/**
 * 地块执行的上下文：把 case 里用到的局部变量与要回传的结果收拢，
 * 避免接口参数随需求膨胀（{@code ChipContext} 的同构设计：输入只读、输出可写）。
 *
 * <p><b>为什么是 class 而不是 record</b>：{@link TileAction#run} 按约定返回 {@code void}，
 * 但地块结算本来就有两个回传值 —— 疾行格要再掷一次（{@code Outcome.reroll()}）、
 * 星币格要把「意外之财 +N」回带给 {@code CrossroadSession}（{@code Outcome.note()}）。
 * record 不可变，装不下这种「实现体写、派发方读」的输出通道；所以这里照
 * {@code ChipContext} 的做法：输入 {@code final}，输出是可变字段，由
 * {@link TileEffects#apply} 在调用后一次性打包成 {@link TileEffects.Outcome}。
 * 这样接口签名保持单方法 {@code void run(player, ctx)}，行为一个字节都没变。</p>
 *
 * <p><b>为什么没有随机源</b>：地块效果里的随机（传送落点、星币数额、卡牌抽取、浣熊朝向）
 * 一直走 {@code TileEffects.RNG} 这一个共享源。改成 {@code player.getRandom()} 会让掷出的
 * 序列整体变化 —— 那不是重构，是改行为，本批（A9）明确不允许。将来若确实要按玩家分源，
 * 把 {@code RandomSource} 加进本类、再把 helper 里的 {@code RNG} 换成 {@code ctx.random()} 即可，
 * {@link TileAction} 不用动。</p>
 *
 * <p><b>为什么没有解析器</b>：结算阶段没有任何一个地块需要重骰或查记录表（那是
 * {@link TileResolver} 与 {@code DiceMods} 在「生成路径」阶段的事），塞一个用不上的
 * {@link TileResolver} 只会变成死字段。</p>
 *
 * <p>线程：只在服务端线程构造与读取，随一次 {@code apply} 生灭，不跨调用共享。</p>
 */
public final class TileContext {

    /** 地块类型（输入） */
    public final TileEffect effect;
    /** 是否来自「项目 5 的随机地块」——商店格据此加送一张随机效果牌（输入） */
    public final boolean fromRandom;

    /** 输出：结算后是否要再掷一次（疾行格） */
    private boolean reroll;
    /** 输出：附带的展示文本（星币格的「意外之财 +N」），无则 {@code null} */
    private String note;

    public TileContext(TileEffect effect, boolean fromRandom) {
        this.effect = effect;
        this.fromRandom = fromRandom;
    }

    /** 输出：请求结算后再掷一次 */
    public void requestReroll() {
        this.reroll = true;
    }

    /** 输出：附带的展示文本 */
    public void note(String text) {
        this.note = text;
    }

    public boolean reroll() {
        return reroll;
    }

    public String noteText() {
        return note;
    }
}
