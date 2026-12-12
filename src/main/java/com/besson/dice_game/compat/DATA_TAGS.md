# 数据标签注入登记（B 类联动）

> 本文件记录**纯 JSON 实现的模组联动**，与 A 类「代码门控」区分。
> 依据：Create 的护目镜能被 Curios 接受，靠的只有 2 个 JSON 文件，零 Java 代码。

## 为什么优先用 B 类

| 维度 | A 类代码门控 | B 类数据标签 |
|---|---|---|
| 载体 | `neoforge.mods.toml` + `isLoaded()` + 隔离类 | 纯 JSON tag |
| 未装目标模组 | 物品消失 | **自动失效，零报错** |
| 性能开销 | 一次类加载 | **零** |
| 适用 | 新增物品/方块/实体 | **给已有物品追加跨模组能力** |

## 已登记项

（暂无。实装时按下面格式追加）

| 目标模组 | 数据文件路径 | 作用 | 状态 |
|---|---|---|---|
| （示例）`curios` | `data/curios/tags/item/charm.json` | 让筹码能放进饰品栏 | 未实装 |

## 格式示例

让筹码「医疗箱」能放进 Curios 的 `charm` 槽：

```json
// src/main/resources/data/curios/tags/item/charm.json
{
  "values": [
    "dice_game:chip_heal_medkit"
  ]
}
```

未装 Curios 时该 JSON 是孤儿数据，Minecraft 直接忽略。

## 反向登记（目标模组的物品进本模组标签）

B 类不只用于「本模组物品进别人标签」，也可以反过来：把目标模组的物品
收进**本模组自己的** tag，让本模组的逻辑无条件接受它们。例如给「可作为
燃料/可作为筹码材料」这类判定用 tag，再在代码里查 tag 而不是查具体 id：

```json
// src/main/resources/data/dice_game/tags/item/chip_materials.json
{
  "replace": false,
  "values": [
    "dice_game:star_coin",
    { "id": "create:brass_ingot", "required": false }
  ]
}
```

`"required": false` 是 B 类反向登记的关键：目标模组的物品不存在时，
这一项被静默跳过，整份 tag 不会解析失败。**凡引用其他 modId 的条目，
一律要写 `"required": false`。**

## 判定顺序

1. 能用 B 类（纯 JSON）就不要写 Java —— 零报错、零开销。
2. 只有需要**新增注册对象**（物品/方块/实体/药效）时才走 A 类。
3. A 类的新增对象，若还要被目标模组的槽位/分类接受，再补一条 B 类标签。
