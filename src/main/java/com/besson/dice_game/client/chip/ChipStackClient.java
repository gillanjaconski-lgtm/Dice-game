package com.besson.dice_game.client.chip;

import com.besson.dice_game.net.ChipStackPayload;
import java.util.HashMap;
import java.util.Map;

/** 客户端持有的一份筹码层数快照（服务端变化时才推送）。 */
public final class ChipStackClient {

    private static final Map<String, Integer> STACKS = new HashMap<>();

    private ChipStackClient() {
    }

    public static void apply(ChipStackPayload p) {
        STACKS.clear();
        if (p.stacks() != null) {
            STACKS.putAll(p.stacks());
        }
    }

    public static int of(String chipId) {
        return STACKS.getOrDefault(chipId, 0);
    }

    public static void clear() {
        STACKS.clear();
    }
}
