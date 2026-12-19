package com.besson.dice_game.gametest;

import com.besson.dice_game.DiceGameMod;
import com.besson.dice_game.tile.CrossroadSession;
import com.besson.dice_game.tile.DiceMods;
import com.besson.dice_game.tile.TileApplyQueue;
import com.besson.dice_game.tile.TileEffect;
import com.besson.dice_game.tile.TileProgress;
import com.besson.dice_game.tile.TileResolver;
import java.util.List;
import java.util.Random;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(DiceGameMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class TileHistoryTests {
    @GameTest(template = "empty")
    public static void pityAndPreview(GameTestHelper h) {
        var p = new TestPlayer(h, "RepeatPreview");
        // ① 连续 20 次未出特殊格（全踩 COIN）后，特殊格倍率恒为 1.0（不再累加保底），仅 COIN 自身降权为 0.45
        for (int i = 0; i < 20; i++) {
            TileResolver.recordPick(p, TileEffect.COIN);
        }
        h.assertTrue(TileResolver.specialWeightMultiplier(p, TileEffect.SHOP) == 1.0D
                && TileResolver.specialWeightMultiplier(p, TileEffect.CHIP) == 1.0D
                && TileResolver.specialWeightMultiplier(p, TileEffect.LOTTERY) == 1.0D,
                "连续未出特殊格不应累加保底倍率");
        h.assertTrue(TileResolver.specialWeightMultiplier(p, TileEffect.COIN) == TileResolver.REPEAT_FACTOR,
                "刚触发过的普通地块自身应降权");

        // ② 预生成路线（含第 16 格岔路保底）不污染 lastTile
        var path = TileResolver.build(p, 20, new Random(1213));
        h.assertTrue(path.fork() != null && TileResolver.lastTile(p) == TileEffect.COIN,
                "预生成路线不应污染上次地块记录");

        // ③ 踩 CHIP 后仅 CHIP 自身降权为 0.45，SHOP 与 LOTTERY 保持 1.0
        TileResolver.recordPick(p, TileEffect.CHIP);
        h.assertTrue(TileResolver.lastTile(p) == TileEffect.CHIP
                && TileResolver.specialWeightMultiplier(p, TileEffect.CHIP) == TileResolver.REPEAT_FACTOR
                && TileResolver.specialWeightMultiplier(p, TileEffect.SHOP) == 1.0D
                && TileResolver.specialWeightMultiplier(p, TileEffect.LOTTERY) == 1.0D,
                "仅同一种特殊格应降权，其它特殊格保持原权重");

        // 指定末格生效后更新 lastTile 为 SHOP，仅 SHOP 降权，CHIP 恢复 1.0
        DiceMods.recordPoint(p, 1, TileEffect.SHOP);
        try {
            TileProgress.resolveAndSend(p, 1);
            h.assertTrue(TileResolver.lastTile(p) == TileEffect.SHOP
                    && TileResolver.specialWeightMultiplier(p, TileEffect.SHOP) == TileResolver.REPEAT_FACTOR
                    && TileResolver.specialWeightMultiplier(p, TileEffect.CHIP) == 1.0D,
                    "指定末格应更新 lastTile 且仅对新末格同种降权");
        } finally {
            TileApplyQueue.clear(p.getUUID());
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void onlyChosenBranchCounts(GameTestHelper h) {
        var p = new TestPlayer(h, "RepeatFork");
        try {
            // ④ 岔路口选路前不更新 lastTile，选中支线后才将 lastTile 更新为选中支线末格
            CrossroadSession.start(p, List.of(
                    List.of(TileEffect.SHOP, TileEffect.LOTTERY),
                    List.of(TileEffect.HEAL, TileEffect.CHIP)));
            h.assertTrue(TileResolver.lastTile(p) == null, "选路前不应提交上次地块记录");
            CrossroadSession.pick(p, 1);
            h.assertTrue(TileResolver.lastTile(p) == TileEffect.CHIP
                    && TileResolver.specialWeightMultiplier(p, TileEffect.CHIP) == TileResolver.REPEAT_FACTOR
                    && TileResolver.specialWeightMultiplier(p, TileEffect.LOTTERY) == 1.0D,
                    "选中支线后应仅将 lastTile 更新为选中支线末格");
        } finally {
            CrossroadSession.clear(p.getUUID());
            TileApplyQueue.clear(p.getUUID());
        }
        h.succeed();
    }
}
