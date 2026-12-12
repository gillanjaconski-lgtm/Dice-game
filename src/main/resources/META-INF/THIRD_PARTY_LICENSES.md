# 第三方许可声明

本模组（骰子游戏 / `dice_game`）在运行时可与下列第三方模组联动。
本文件说明涉及的许可边界，以及本项目为遵守这些许可所做的具体处理。

**本项目自身的许可范围（与根目录 `LICENSE` 的 2026-11-21 声明一致）：**

- **项目自有内容**：源代码、构建脚本、数据、自有美术与音频采用 **MIT License**
  （根目录 `LICENSE` / 随 jar 分发的 `META-INF/LICENSE`）；原「代码 MIT / 自有素材 ARR」分割已废止。
- **第三方素材**：仍按各自来源许可使用，不因项目采用 MIT 而重新许可；作者、来源、使用范围与许可见下文。
- **第三方依赖**：Create、车万女仆等运行时联动/依赖的模组遵循其自身许可。

**License scope:** project-owned code, scripts, data, art and audio are under the **MIT License**, as stated
in `LICENSE` since 2026-11-21. Third-party assets and dependencies retain their own source licenses;
the project license does not override the notices below.

**本文件随 jar 分发**：构建时会有一份副本位于产物内的
`META-INF/THIRD_PARTY_LICENSES.md`（源文件在
`src/main/resources/META-INF/THIRD_PARTY_LICENSES.md`）。
这是 MIT（保留版权与许可声明）与 CC BY（随作品提供署名）的共同要求。

---

## Create（机械动力）

- **项目**：Create
- **版本**：`create-1.21.1-6.0.10`
- **来源**：https://github.com/Creators-of-Create/Create
- **版权**：Copyright (c) The Create Team / The Creators of Create

### 双许可结构（按 Create 的 `LICENSE.md` 原文）

Create 采用**按目录划分的双许可**：

| 目录 | 许可 | 含义 |
|---|---|---|
| `src/main/resources/assets/` 下**所有文件** | **All Rights Reserved** | 不可复制、修改、再分发 |
| **其余所有文件**（Java 代码、`data/` 下的 json、`META-INF/`、mixin 配置） | **MIT License** | 可复制、修改、合并、发布、再授权、商业使用 |

MIT 的唯一义务是保留版权声明与许可声明。

### 本项目使用了 Create 的什么

#### 1. 代码继承与调用（MIT 部分 —— 合规）

| 涉及文件 | 用到的 Create 类型 | 性质 |
|---|---|---|
| `compat/create/CreateCrankBlock.java` | `DirectionalKineticBlock`、`IBE`、`AllShapes.CRANK` | 继承 + 调用 public API |
| `compat/create/CreateCrankBlockEntity.java` | `GeneratingKineticBlockEntity`、`AllBlocks.HAND_CRANK` | 继承 + 调用 public API |
| `compat/create/CreateCrankRenderer.java` | `KineticBlockEntityRenderer`、`AllPartialModels.HAND_CRANK_HANDLE` | 继承 + 调用 public API |
| `compat/create/CreateDispatch.java` | `BlockStressValues.CAPACITIES` | 调用 public API |
| `compat/create/CreateCrankHandler.java` | `AllBlocks.HAND_CRANK` | 调用 public API |
| `compat/create/CreateCrankClient.java` | 无（仅注册渲染器） | 无直接引用 |
| `compat/create/mixin/HandCrankUseMixin.java` | `HandCrankBlock`、`HandCrankBlockEntity`（`@Inject` 改写） | Mixin 注入（MIT 允许） |
| `compat/create/mixin/HandCrankStressMixin.java` | `GeneratingKineticBlockEntity`（stress capacity 注入） | Mixin 注入（MIT 允许） |
| `compat/create/CrankStressBonus.java` | `BlockStressValues.CAPACITIES` | 调用 public API |
| `compat/create/CrankStressTiers.java` | 无（仅纯数据档位表） | 无直接引用 |

上述均为 **MIT 许可的代码**，允许继承与修改。本文件即为保留版权声明的载体。

#### 2. 素材引用（All Rights Reserved 部分 —— 本项目**不复制**）

Create 的 `assets/` 是 All Rights Reserved，因此本项目**没有复制任何** Create 的
模型、贴图、blockstates、语言文件或音效。全部改为**运行时资源引用**：

| 用途 | 本项目的文件 | 内容 | 说明 |
|---|---|---|---|
| 方块模型 | `assets/dice_game/models/block/create_crank.json` | `{"parent": "create:block/hand_crank/block"}` | 仅声明继承关系，真正的模型在 Create 的 jar 里 |
| 物品模型 | `assets/dice_game/models/item/create_crank.json` | `{"parent":"create:block/hand_crank/item"}`（单行紧凑） | 同上。**2026-11-16 改为紧凑格式**，见下方「逐字节去重」 |
| 掉落物 | 无文件 | `AllBlocks.HAND_CRANK.asStack()` | 运行时构造 ItemStack |
| 手柄动画 | 无文件 | `AllPartialModels.HAND_CRANK_HANDLE` | 运行时引用 partial model |
| 碰撞箱 | 无文件 | `AllShapes.CRANK` | 运行时引用 VoxelShape |
| blockstates | `assets/dice_game/blockstates/create_crank.json` | 自写（6 个 facing variant） | 只引用 `dice_game:block/create_crank`，**不含** Create 的 waterlogged 变体 |

**「运行时引用」与「复制」的区别**：

- **复制（侵权）**：把 Create 的 `hand_crank/block.json` 内容整段抄进我们的 json。
- **运行时引用（合规）**：我们的 json 只有一行 `parent`，游戏加载时由 Minecraft 的
  资源系统去 Create 的 jar 里取模型。这等价于「引用第三方库」，而非「分发第三方库」。

#### 逐字节去重（2026-11-16）

「运行时引用」的 json 因为只写一行 `parent`，存在一个副作用：**它可能与 Create 的
同名文件逐字节相同**，从而在客观证据上等于「复制」。已做哈希比对并处理：

| 本项目文件 | 改前 sha256 | Create 对应文件 | 改后 sha256 | 结论 |
|---|---|---|---|---|
| `models/item/create_crank.json` | `B2B3E2F8…BCE265`（46 字节） | `assets/create/models/item/hand_crank.json`（sha256 **相同**） | `CFDD499A…D412D8A7`（41 字节，单行紧凑） | **已不再相同** |
| `models/block/create_crank.json` | `D8B9D7F8…A04F58AD` | 无（已对 Create jar 内全部 **2684** 个 `assets/**/models/**/*.json` 逐一比对） | 未改动 | 本来就不同，无需处理 |

物品模型改为单行紧凑格式 `{"parent":"create:block/hand_crank/item"}`，
**语义完全不变**（同一个 parent 字符串），仅去掉了空白与换行。

#### 3. 本项目**未**使用 Create 的内容

- 未复制任何 `.png` 贴图（`axis.png`、`axis_top.png`、`andesite_casing_short.png` 等）
- 未复制任何 `assets/create/` 下的 json
- 未打包 Create 的任何 class 到本模组 jar
- 未复制 Create 的语言文件

### 本项目自己的素材

`assets/dice_game/textures/item/chip/icon/create_crank.png` 是本项目自有素材
（源文件：`用户素材文件/星光竞技场材质记录/遗物/曲柄.png`），与 Create 无关。

---

## Artifacts（奇异饰品）

- **项目**：Artifacts
- **版本**：`artifacts-neoforge-13.2.5`
- **来源**：https://github.com/ochotonida/artifacts
- **作者**：ochotonida
- **许可**：**MIT License**
  （依据：jar 内 `META-INF/neoforge.mods.toml` 的 `license="MIT"` 字段）

### 本项目借鉴了什么

「方块值」这套资源的设计**借鉴**自 Artifacts 的「氦气火烈鸟」
（Helium Flamingo，`artifacts.component.ability.SwimInAir` + `artifacts.component.SwimData`）。
**借鉴的是交互与语义设计，不是代码，也没有复制任何素材。**

| 借鉴点 | Artifacts 的做法（反汇编依据） | 本项目的对应实现 |
|---|---|---|
| HUD 位置与形状 | `HeliumFlamingoOverlay#renderOverlay`：贴饥饿条上方、按 9×9 图标铺格 | `client/chip/LayerHud#drawBlockBar`（自有贴图 `block_value.png` / `block_value_half.png`） |
| **右对齐、向左扩展** | 字节码 `x = guiWidth/2 + 91`，循环里 `x - i*8 - 9` —— 基准点在右侧，格子往左排 | `LayerHud#drawBlockBar` 固定 `rightEdge`，`startX - i*PIP_STEP` |
| **创造模式不消耗** | `SwimData#shouldDeplete`：`isSwimming && !player.isCreative() && ...` —— 创造模式直接不进消耗分支 | `chip/layer/LayerStore#isFreeInCreative` / `canAfford` / `spend` |
| 满值淡化显示 | 进度为满时不画（`return false`） | 满值时整体 alpha = 0.42（本项目改版，见企划 2026-11-12） |

### 未使用 Artifacts 的内容

- **未复制任何代码**：本项目的方块值实现是独立编写的 Java，未粘贴 Artifacts 的源码或反编译产物
- **未复制任何素材**：`textures/gui/chip/block_value*.png` 是本项目自有素材
  （源文件：`用户素材文件/星光竞技场材质记录/psb/筹码.psb`）
- **未打包 Artifacts 的任何 class**，运行时也不加载它（无 `com.ochotonida` / `artifacts.*` 引用）
- 未使用其 `EquipmentAbility` / `SwimInAir` / `SwimData` 等类型，仅**参照语义自行实现**

### 许可合规结论

MIT 是宽松许可，允许借鉴、修改、再分发，唯一义务是保留版权与许可声明 ——
**本段即为该声明**。MIT 无传染性，本项目（`All Rights Reserved`）可以正常发布。

---

## MoesTweaks

- **许可证**：MIT License
- **版权**：Copyright (c) 2024 MoePus
- **仓库**：https://github.com/MoePus/MoesTweaks

**借鉴内容**（仅语义，零 Mixin 重写）：

- `chip/ChipAirJump.java` / `client/chip/ChipAirJumpClient.java`：
  多段跳的**语义**参考其两段 Mixin（`LocalPlayerMixinDoubleJmp` + `ServerPlayerMixinDoubleJmp`）——
  跳跃键上升沿触发、落地复位、清摔落距离。

**实现差异**：本项目不使用 Mixin，改为「客户端跳跃键上升沿发包 + 服务端校验后跳」；
无跳跃次数上限（改为方块值付费）；门槛由 `LayerStore.canAfford(BLOCK, 2)` 判定。

---

## Iron's Spells 'n Spellbooks（Iron的法术与魔法书）

- **许可证**：All Rights Reserved
- **版权**：Copyright (c) Iron431
- **仓库**：https://github.com/iron431/Irons-Spells-n-Spellbooks

**借鉴内容**（仅原版 API 用法与功能常数，未使用任何 Iron's 代码类型或美术资源）：

- `combat/GunsmithBreak.java`：技能卡「枪匠」的冲刺位移手感参考其「伏特打击」法术，
  涉及 `Mth.lerp(0.75, ...)` 的冲量插值、`connection.teleport(y+1, ...)` 的抬升、
  `hurtMarked` 与 `invulnerableTime` 的处理顺序。

**声明**：以上均为**原版 Minecraft API** 的组合用法与数值常量，
本项目**未复制** Iron's Spells 的任何源代码、类、方法或资源文件。
（已核验：部署 jar 内 `io/redspace` 常量池引用为 0，无任何 Iron's 素材。）

**若版权方认为上述借鉴超出合理范围，请联系我们，我们将立即调整实现。**

---

## Relics（遗物）

- **许可证**：All Rights Reserved
- **仓库**：https://github.com/Octo-Studios/relics

**说明**：本项目 UI 的**交互设计思路**曾参考该模组。
经静态取证（标识符检索、常量池引用、231 个 PNG 哈希比对），
本项目**未复制** Relics 的任何代码、类名、标识符或美术资源。

若版权方认为有不当之处，请联系我们，我们将立即调整。

---

## Traveler's Backpack（旅行者背包）

- **许可证**：GNU Lesser General Public License
- **仓库**：https://github.com/Tiviacz1337/Travelers-Backpack

**借鉴内容**：`data/RoleEquip.java` 的「技能卡装备」使用 NeoForge 公共 API
`AttachmentType` + `copyOnDeath` + `ItemStack.OPTIONAL_CODEC` 的**惯用法**。

**未使用** Traveler's Backpack 的任何代码或类型（已核验：部署 jar 内 `com/tivacz` 引用为 0）。

---

## Caelus API

- **许可证**：GNU Lesser General Public License v3.0 or later
- **仓库**：https://github.com/illusivesoulworks/caelus

**说明**：`chip/ChipGlide.java` 与 `mixin/PlayerGlideMixin.java` /
`mixin/LivingEntityGlideMixin.java` 解决的是**同一个问题**（绕过原版只认胸甲槽的滑翔判定），
但实现方式完全不同：本项目 Mixin 的是原版 `Player#tryToStartFallFlying` 与
`LivingEntity#updateFallFlying` 的 HEAD，Caelus 是 Mixin `setSharedFlag` 并依赖
`ELYTRA_FLIGHT` 属性。**未使用 Caelus 的任何 API 或代码。**

---

## Tweakeroo / Tweakeroo-Forge / Tweakerge

- **许可证**：GNU Lesser General Public License v3.0（LGPLv3）
- **原版仓库（Tweakeroo）**：https://github.com/sakura-ryoko/tweakeroo
- **别名 / 移植版 Tweakerge**：`tweakerge` 是 Tweakeroo 的 **1.21.1 NeoForge 移植版**
  （原包名仍为 `fi.dy.masa.tweakeroo`，即 Tweakeroo 的代码移植）。
  - **Tweakerge 作者**：TexTrue、CagayakeGirls（移植）、masa（原作者）
  - **Tweakerge 许可证**：LGPLv3（依据：`tweakerge-0.4.3+mc1.21.1.jar` 内
    `META-INF/neoforge.mods.toml` 的 `license="LGPLv3"`、`displayName="Tweakerge"` 实测）
  - **本地 jar 参考**：`tweakerge-0.4.3+mc1.21.1.jar`

**借鉴内容**：`client/chip/ChipBlockToolClient.java`（万用工具 `block_tool`）的「破坏无冷却」
参考其 `DISABLE_BLOCK_BREAK_COOLDOWN` 功能 —— 该功能在 **Tweakeroo 原版**与
**Tweakerge（NeoForge 移植版）** 中都存在，本项目参考的是该**功能思路**，通过反射修改客户端
`MultiPlayerGameMode#destroyDelay`（旧映射名 `blockBreakingCooldown`）。
**未复制其任何代码**（Tweakeroo / Tweakerge 均为 LGPLv3，本项目仅参考功能设计，不使用其源码）。

---

## time-in-a-bottle

- **许可证**：未取证（本地无该模组 jar）
- **仓库**：https://github.com/RealMangorage/time-in-a-bottle

**借鉴内容**：`chip/ChipFurnaceBoost.java` 的「强化熔炉」参考其做法——
不修改目标方块实体的私有字段，而是每 tick **额外调用一次** `BlockEntityTicker`。
**未使用其任何代码。**

---

## L2 家族（L2Library / L2MenuStacker / L2Hostility / L2Complements）

- **项目**：L2Library（含内嵌 `l2core` / `l2serial` / `l2tabs` / **L2MenuStacker**）、
  L2Hostility、L2Complements
- **版本**：`l2library-3.0.10`（内嵌 `l2menustacker-3.0.10`）、`l2hostility-3.0.18`、
  `l2complements-3.1.3`
- **作者**：lcy0x1
- **许可**：**LGPL-2.1**
  （依据：各 jar 内 `META-INF/neoforge.mods.toml` 的 `license` 字段实测值 ——

  | jar | `license` 字段 |
  |---|---|
  | `l2library-3.0.8` / `l2library-3.0.10`（外层） | `LGPL-2.1` |
  | `l2menustacker-3.0.10`（藏在 `l2library-3.0.10.jar` 的 `META-INF/jarjar/l2menustacker-3.0.10.jar` 里，由 NeoForge JarJar 运行时展开） | `LGPL-2.1` |
  | `l2hostility-3.0.18` | `LGPL-2.1` |
  | `l2complements-3.1.3` / `l2complements-3.0.16` | `LGPL-2.1` |

  注意 `l2hostility-2.5.19` 的 `license` 是 `All rights reserved`，与 3.x 不同。）

### 本项目借鉴了什么

1. 「随身工作台」筹码（`block_bench`）的**机制**参考了 **L2MenuStacker** 的 quick access：
   客户端在 `ScreenEvent.MouseButtonPressed.Pre` 拦右键 → 发 C2S 包 → 服务端
   `player.openMenu(new SimpleMenuProvider(...))` 打开 `CraftingMenu`。
   涉及文件：`chip/ChipBench.java`、`client/chip/ChipBenchClient.java`、
   `net/QuickBenchPayload.java`。
2. 「同一事件阶段内只读一次」的**缓存思路**参考了 **L2Hostility** 的 `TraitEffectCache`，
   涉及文件：`chip/ability/ChipContext.java`。

**借鉴的是机制与思路，不是代码。本项目未复制任何 L2 的源码或反编译产物。**

#### 「随身工作台」逐项对照（反编译依据）

| 借鉴点 | L2MenuStacker 的做法（`javap` 反编译依据） | 本项目的对应实现 |
|---|---|---|
| 右键拦截事件 | `SlotClickEventHandler#onScreenRightClick`，`@EventBusSubscriber(Dist.CLIENT, modid="l2menustacker")` | `client/chip/ChipBenchClient#onMousePressed`，`@EventBusSubscriber(Dist.CLIENT, modid="dice_game")` |
| 取鼠标下的槽 | 公开方法 `screen.getSlotUnderMouse()` | 公开方法 `screen.getSlotUnderMouse()`（原版 API 唯一入口；2026-11-16 之前本项目的写法是反射 protected 字段 `hoveredSlot`，为消除反射失败静默停用的风险路径改为公开方法，行为不变） |
| 目标物品判定 | 物品 tag `l2menustacker:quick_access`（tag 驱动，覆盖 6 种原版工作台方块） | **硬编码** `Items.CRAFTING_TABLE`（单物品） |
| 堆叠判定 | `isStackable() && count > 1` → 放行原版 | `stack.getCount() != 1` → 放行原版（语义近似，写法不同） |
| 前置条件 | 无（装了 L2 就生效） | 必须装配 `block_bench` 筹码 + 非决斗中 |
| 未满足条件时 | 直接 `return`，**不**取消事件 | **仍然 `setCanceled(true)`**（没装筹码时谁都别开） |
| 事件优先级 | 裸 `@SubscribeEvent`（默认 `NORMAL`） | `EventPriority.HIGHEST` |
| 网络包 | `l2serial` 框架的 `SlotClickToServer(type, index, slot, wid)` 记录类，走 `PacketHandler.toServer` | NeoForge 标准 `CustomPacketPayload` 空包（`StreamCodec.unit`），id `dice_game:quick_bench` |
| 服务端分发 | 两级注册表：`SlotClickHandler.MAP`（`ResourceLocation`→handler）+ `QuickAccessClickHandler.MAP`（`Item`→`QuickAccessAction`） | 单函数直调 `ChipBench#open(ServerPlayer)` |
| 打开菜单 | `openMenu(new SimpleMenuProvider(factory.create(wid,inv,new DummyHandler(p)), Component.translatable("container.crafting")))` | `openMenu(new SimpleMenuProvider((wid,inv,p)->new CraftingMenu(wid,inv), Component.translatable("container.crafting")))` |
| `ContainerLevelAccess` | 自定义 `DummyHandler`（`evaluate` 恒 `Optional.empty()`），3 参 `CraftingMenu(int, Inventory, ContainerLevelAccess)` | 2 参构造器 `CraftingMenu(int, Inventory)`，内部传 `ContainerLevelAccess.NULL` |
| 自定义 MenuType / Screen | 无（复用 `MenuType.CRAFTING` / 原版 `CraftingScreen`） | 无（同上） |
| Mixin | 该功能不需要（其 mixin 只用于菜单栈与鼠标保持） | 该功能不需要（本项目 mixin 只有鞘翅两个） |
| 鼠标位置处理 | `CacheMouseToClient` 包 + `MinecraftMixin` 保鼠标 | 无（改为 `alreadyOpen` 判断避免二次开台） |
| tooltip 提示 | `l2menustacker.tooltip.quick_access` =「在GUI中右键打开」 | 无 |

> **关于「打开菜单的 API 形状相同」**：`ServerPlayer.openMenu(MenuProvider)` 是 1.21.1 唯一的
> 服务端开菜单公开入口，`SimpleMenuProvider` 是 `MenuProvider` 的唯一现成实现，
> `"container.crafting"` 是原版 lang 键 —— 原版 `CraftingTableBlock#getMenuProvider` 的字节码
> 就是这个形状。这属于「原版 API 的唯一组合方式」，不构成对本模组的复制。

#### 关于 L2Hostility：它根本没有工作台功能

曾有一处记录误认为参考对象是 L2Hostility。经全量扫描，**L2Hostility 里不存在任何
工作台 / 合成菜单 / 便携合成相关功能**：

| 取证项 | 结果 |
|---|---|
| 三个版本的 jar 全量 class 扫描 | `l2hostility-3.0.18`（**319** 个 class）、`l2hostility-3.0.12`（**316** 个）、`l2hostility-2.5.19`（**336** 个）—— 条目名匹配 `bench\|workbench\|crafting\|portable` 均无 class 命中 |
| 常量池关键词扫描（`quick_access` / `QuickAccess` / `CraftingMenu` / `SimpleMenuProvider` / `openMenu` / `crafting_table`） | 3.0.18 与 3.0.12 均 **0 命中**；2.5.19 仅 1 处 `openMenu`，位于 `compat/curios/EntityCuriosListMenu`（curios 饰品列表菜单，不是工作台） |
| trait 全枚举 | **64** 个 trait 全部为战斗词条（适应 / 摄魂 / 破魔 / 反射 / 再生 / 烈焰 / 腐蚀 / 侵蚀 / 分裂 / 引力 / 领主 …），**无** `PortableWorkbenchTrait` 之类 |
| lang 关键词 | `assets/l2hostility/lang/zh_cn.json` 匹配 `工作台\|合成\|便携\|crafting\|bench\|table` → **0 命中** |
| mixin 配置 | `l2hostility.mixins.json` 的 `"client": []` —— 客户端一个 mixin 都没有，不可能在客户端拦 `ScreenEvent` |

真正的参考源是同一作者的 **L2MenuStacker**（作为 `l2library` 的 JarJar 内嵌子模组分发），
许可同为 LGPL-2.1。`chip/ability/ChipContext.java` 那处参考的是 L2Hostility 的
`TraitEffectCache`（事件级缓存），与本表的工作台功能无关。

### 未使用 L2 的内容

- **未复制任何代码**：逐方法对照无对应；重合部分仅「NeoForge 事件三件套
  （`instanceof` 界面 + 右键判断 + `setCanceled`）」与
  「`openMenu` + `SimpleMenuProvider` + `Component.translatable("container.crafting")`」，
  后者与原版 `CraftingTableBlock#getMenuProvider` 同形
- **`dev.xkmc.*` import 数 = 0**（全项目 import 扫描：0 命中）。源码里仅有的 3 处 L2 字样
  全部位于 Javadoc 注释（`chip/ChipBench.java`、`client/chip/ChipBenchClient.java`、
  `chip/ability/ChipContext.java`），代码（非注释）中零命中
- **未调用 L2 的任何 API**，运行时也不依赖 L2（未装 L2 的实例里本筹码照常工作）
- **未复制任何素材**：贴图 `assets/dice_game/textures/item/chip/icon/block_bench.png`
  为自有素材；模型 `chip_block_bench.json` 只引用自有贴图；lang 键为自有
  `chip.dice_game.block_bench.*`，与 `l2menustacker.tooltip.quick_access` 无重合
- **未打包 L2 的任何 class**：对部署产物做常量池全扫，`dev/xkmc`、`l2menustacker`、
  `l2library`、`l2hostility`、`l2complements` 的引用数均为 **0**

### 许可合规结论

LGPL-2.1 的传染条件是「基于该库的修改版本」或「与之链接的作品」。本项目既未修改、
也未链接 L2，仅独立实现了同一**功能**（功能与机制不受版权保护）。
**本项目（All Rights Reserved）可以正常发布，无需将 `block_bench` 部分以 LGPL 开源。**

---

## 暮色森林（Twilight Forest）

- **项目**：Twilight Forest
- **版本**：`twilightforest-1.21.1-4.8.3345-universal`
- **来源**：https://github.com/TeamTwilight/twilightforest
- **许可**：**LGPL-2.1**
  （依据：jar 内 `META-INF/neoforge.mods.toml` 的 `license` 字段实测为
   `GNU LESSER GENERAL PUBLIC LICENSE Version 2.1`）

### 本项目借鉴了什么（仅语义，无代码）

| 借鉴点 | 暮色森林的做法（反编译依据） | 本项目的对应实现 |
|---|---|---|
| 死亡保留物品 | `twilightforest.events.CharmEvents#handleCharmOfKeeping` + `stockKeepsakeCasket`：把物品暂存进**玩家持久 NBT**（`CHARM_INV_TAG`），靠 `kept_on_death` 物品标签决定保留范围 | `chip/ChipKeepsake`：死亡事件里「先 `copy()` 再 `setItem(i, ItemStack.EMPTY)` 清空原格」，暂存进 **`SavedData`**（世界存档，按玩家 UUID），**显式不用玩家 NBT** |
| 归还时机 | `CharmEvents#returnItemsOnRespawn`（`PlayerRespawnEvent`，跳过 `isEndConquered()`） | `ChipKeepsake#onRespawn`（`PlayerRespawnEvent`，同样跳过 `isEndConquered()`） |
| 死亡取消 | `applyCharmOfLife`（`HIGHEST`）→ `handleCharmOfLife` → `LivingDeathEvent#setCanceled(true)` | `chip/ChipLethalGuard#onDeath`（`HIGHEST`）→ `trigger` → `setCanceled(true)` |
| 物品消耗 | `TFItemStackUtils.consumeInventoryItem`（按背包顺序找护符） | 自写 `findConsumable`（按 副手 > 主手 > 头/胸/腿/脚 > 背包 的槽位优先级遍历） |
| 图腾钩子 | 未使用 | 使用 NeoForge 官方钩子 `CommonHooks#onLivingUseTotem`（别的模组可以否决） |

**借鉴的是「在死亡事件里取消 / 暂存」这一机制，不是代码。本项目未复制任何暮色森林的源码或反编译产物。**

### 未使用暮色森林的内容

- **未复制任何代码**：`twilightforest.*` import 数 = **0**，全项目扫描 0 命中
- **未使用其任何类型**：源码里唯一的关联是 `compat/ModIds.java` 的
  `TWILIGHT = "twilightforest"` 字符串常量（**预留常量，当前 refs = 0**，不参与任何分支条件）
- **未复制任何素材**、未打包任何 class、未引用其 `kept_on_death` 标签
- 运行时完全不依赖暮色森林

### 许可合规结论

仅借鉴「在死亡事件里取消 / 暂存」这一**机制**，实现载体（`SavedData` vs 玩家持久 NBT）、
暂存范围（自有的筹码判定 vs `kept_on_death` 标签）与消耗逻辑均为自研。
LGPL 传染条件未触发，本项目可正常发布。

---

## MaidUseHandCrank（女仆摇曲柄）

- **许可证**：MIT（代码）/ CC BY-NC-SA 4.0（素材）
- **作者**：sch246
- **仓库**：https://github.com/sch246/MaidUseHandCrank
- **modId**：`muhc`

**借鉴内容**（仅架构思路，代码为自写）：

摇柄筹码的「应力由摇动者写入方块实体」机制，参考了该模组把应力存在
`HandCrankBlockEntity` 上、由女仆的摇曲柄任务写入的做法。具体涉及：

- 应力存储在方块实体（而非方块类型）上的思路
- `lastCapacityProvided` 必须与返回值同步（否则区块重载时应力网漂移）
- 注入点选在 `KineticBlockEntity.calculateAddedStressCapacity`（因为
  `HandCrankBlockEntity` 自身没有声明该方法）

**本项目未使用该模组的任何代码或素材。** 上述均为阅读其字节码后理解的架构思路，
实现代码完全自写。

MIT 许可全文见 https://github.com/sch246/MaidUseHandCrank/blob/master/LICENSE
CC BY-NC-SA 4.0 全文：https://creativecommons.org/licenses/by-nc-sa/4.0/

---

# 音频素材（Audio Credits）

本项目部分音效来自 [freesound.org](https://freesound.org)，按 **Creative Commons Attribution**
（CC BY 3.0 / CC BY 4.0）许可使用。已做剪辑与格式转码，**原许可与作者归属不变**。

来源清单原始记录：`用户素材文件/星光竞技场材质记录/声音/需署名音效.txt`
（该文件另列有大量 **Creative Commons 0** 素材，CC0 不要求署名，故不在下表内）。

| 用途 | 音效名称 | 作者 | 许可 | 来源 |
|---|---|---|---|---|
| 筹码出金音效 | Menu confirm, synth (Bright & Punchy Rhythm Game Sounds) | packsmithy | CC BY 4.0 | https://freesound.org/s/876711/ |
| 进入星斗场音效 | Coin insert or collecting item | AceOfSpadesProduc100 | CC BY 4.0 | https://freesound.org/s/341629/ |
| 攻击-重击 | tmnt_2012_donnie_bo_staff_hit_sound_FINAL_01182025_COMPRESSED_VERSION_distorted_05032026 | Artninja | CC BY 4.0 | https://freesound.org/s/852741/ |
| 攻击-重击（原始未压缩版） | tmnt_2012_donnie_bo_staff_hit_sound_FINAL_01182025 | Artninja | CC BY 4.0 | https://freesound.org/s/785702/ |
| 敲铃声 | The bells of Parrocchia S. Giovanni Battista, Sperlinga, Sicily | iainmccurdy | CC BY 4.0 | https://freesound.org/s/876506/ |
| 花钱音效 | Coins falling onto a table | Alienguy500 | CC BY 4.0 | https://freesound.org/s/859197/ |
| 敲铃音效 | Singing Bowl Hit | Clearwavsound | CC BY 3.0 | https://freesound.org/s/541036/ |
| 激光音效5 | Robot Blaster Gun Sounds | mikiko850 | CC BY 4.0 | https://freesound.org/s/851166/ |
| 胜利欢呼 | WALLA Ballpark Cheer William Tell Overture Organ | AshFox | CC BY 3.0 | https://freesound.org/s/191915/ |
| 板砖下落音效 | cartoon-long-throw.wav | copyc4t | CC BY 4.0 | https://freesound.org/s/482735/ |
| 汽笛音效 | cartoon_siren_whistle_001.wav | soundscalpel.com | CC BY 3.0 | https://freesound.org/s/110390/ |
| 进入星斗场激光音效 | Scifi Laser Gun Firing | TannerSound | CC BY 4.0 | https://freesound.org/s/495054/ |
| 使用效果牌音效 | Magical UI Selection Stinger - Mysterious Fantasy Game SFX | TommasoMotteran | CC BY 4.0 | https://freesound.org/s/875968/ |
| 技能音效 | Mystic Rune Stinger – Viking Percussion Magic | TommasoMotteran | CC BY 4.0 | https://freesound.org/s/868220/ |
| 星斗场下界 BGM | Synth Arpeggio Loop with Drums | JonathanArcher | CC BY 4.0 | https://freesound.org/s/860089/ |

**注**：本项目计划在正式发布前用原创音效替换上述素材。替换后将移除本节。

CC BY 3.0 全文：https://creativecommons.org/licenses/by/3.0/
CC BY 4.0 全文：https://creativecommons.org/licenses/by/4.0/

### 完整来源清单（2026-11-20 追加补全）

> 说明：上表 15 条为**实际打包进 jar 的 41 个 ogg** 对应的主要 CC BY 署名（已核对
> `sounds.json` 的 **41** 个事件 ↔ `sounds/` 目录 **41** 个 ogg，一一对应、无缺失无孤儿）。
> 其中 **2 个**（`mount/skid.ogg`、`mount/copper_engine.ogg`）来自 Automobility（MIT，见下文章节），
> 其余 39 个来自 freesound。由于部分 ogg 由多条音效剪辑拼合、且清单本身有 **75 条**
> （编号 1–66，其中 #53 与已有条目重复、另有 8 条无编号的补充条目），无法 100% 精确一一对应到
> 「某个 ogg ↔ 某条清单」，为**不漏署名**，此处将 `用户素材文件/星光竞技场材质记录/声音/需署名音效.txt`
> 的**整份 75 条清单完整照录**（含 CC0 条目，CC0 亦列出链接以便追溯；CC BY / Attribution 类均已含作者+链接+许可）。

| # | 用途 / 说明 | 音效名称 | 作者 | 许可 | 来源 |
|---|---|---|---|---|---|
| 1 | 筹码出金音效 | Menu confirm, synth (Bright & Punchy Rhythm Game Sounds) | packsmithy | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/876711/ |
| 2 | 进入星斗场音效 | Coin insert or collecting item | AceOfSpadesProduc100 | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/341629/ |
| 3 | 金币声 | 8 bit blast.wav | Projecteur | Creative Commons 0 (CC0) | https://freesound.org/s/559622/ |
| 4 | 星斗场 bgm | Brylie Christopher Oxley sequencing 2018-05-20 | brylie | Creative Commons 0 (CC0) | https://freesound.org/s/429346/ |
| 5 | 机器人技能音效 | Techno Beat | Erelda_of_Enchanted | Creative Commons 0 (CC0) | https://freesound.org/s/592209/ |
| 6 | 星斗场夜晚 bgm | Happy Chill Electro Diddly 118bpm | CVLTIV8R | Creative Commons 0 (CC0) | https://freesound.org/s/805149/ |
| 7 | 星斗场强敌 | LaserAttack.wav | VABsounds | Creative Commons 0 (CC0) | https://freesound.org/s/443865/ |
| 8 | 激光音效 | Chiptune Kick 1 | IanStarGem | Creative Commons 0 (CC0) | https://freesound.org/s/341814/ |
| 9 | 星斗场末地 bgm | The Best Commercial Music | Seth_Makes_Sounds | Creative Commons 0 (CC0) | https://freesound.org/s/690126/ |
| 10 | 短暂的"咻" | [SFX] bird chirp / click thing / hi - bip / thing thinger | waveplaySFX | Creative Commons 0 (CC0) | https://freesound.org/s/218043/ |
| 11 | 虚幻风 bgm | Edgy Game Music [120bpm] | Seth_Makes_Sounds | Creative Commons 0 (CC0) | https://freesound.org/s/702337/ |
| 12 | 星斗场 pvp_bgm | Funky Beats 2 | Ncone | Creative Commons 0 (CC0) | https://freesound.org/s/723173/ **（未打包：包内无该 BGM，仅留条目备追溯）** |
| 13 | 科技派系筹码音效 | Bouncing Power Up 1_4 | Joao_Janz | Creative Commons 0 (CC0) | https://freesound.org/s/478343/ |
| 14 | 星斗场击飞震动音效 | Echoing Retro Impact | IndyArts | Creative Commons 0 (CC0) | https://freesound.org/s/756357/ |
| 15 | 坏事件音效 | successful.mp3 | Kastenfrosch | Creative Commons 0 (CC0) | https://freesound.org/s/162473/ |
| 16 | 坏事件音效2 | Startled Fall | Jerimee | Creative Commons 0 (CC0) | https://freesound.org/s/527529/ |
| 17 | 坏事件音效3 | Retro You Lose SFX | suntemple | Creative Commons 0 (CC0) | https://freesound.org/s/253174/ |
| 18 | 命运指引音效 | Ethereal Woosh.wav | newagesoup | Creative Commons 0 (CC0) | https://freesound.org/s/462089/ |
| 19 | 路障音效 | Sad Blub.wav | pschrandt | Creative Commons 0 (CC0) | https://freesound.org/s/428076/ |
| 20 | 定向爆破音效 | Two Explosions | Goomba87000 | Creative Commons 0 (CC0) | https://freesound.org/s/848083/ |
| 21 | 激光音效2 | Sound Design Impact 4 | CAT-FOX_ALEX | Creative Commons 0 (CC0) | https://freesound.org/s/877323/ |
| — | （补充条目） | Bottles in cellar | Eoghan_HS | Creative Commons 0 (CC0) | https://freesound.org/s/875285/ |
| 22 | 攻击-重击 | tmnt_2012_donnie_bo_staff_hit_sound_FINAL_01182025_COMPRESSED_VERSION_distorted_05032026 | Artninja | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/852741/ |
| — | （补充条目） | tmnt_2012_donnie_bo_staff_hit_sound_FINAL_01182025 | Artninja | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/785702/ |
| 23 | 敲铃声 | The bells of Parrocchia S. Giovanni Battista, Sperlinga, Sicily | iainmccurdy | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/876506/ |
| 24 | 坠落音效 | Cartoon Falling Whistle | se2001 | Creative Commons 0 (CC0) | https://freesound.org/s/518104/ |
| 25 | 坏事件音效4 | G39-03-Cartoon Boings.wav | craigsmith | Creative Commons 0 (CC0) | https://freesound.org/s/438620/ |
| 26 | 好事件、保障点音效 | Victory Jingle | JoanStar | Creative Commons 0 (CC0) | https://freesound.org/s/844831/ |
| 27 | 花钱音效 | Coins falling onto a table | Alienguy500 | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/859197/ |
| 28 | 收钱音效 | Coin_Flip | Mediasaur | Creative Commons 0 (CC0) | https://freesound.org/s/788074/ |
| 29 | 敲铃音效 | Singing Bowl Hit | Clearwavsound | Attribution 3.0 (CC BY 3.0) | https://freesound.org/s/541036/ |
| 30 | 传送音效 | Teleport - Rpg | colorsCrimsonTears | Creative Commons 0 (CC0) | https://freesound.org/s/563542/ |
| 31 | 咻咻咻 | Frequency Shifting Delayed Sci-Fi Warp Sound | SomeUsername0 | Creative Commons 0 (CC0) | https://freesound.org/s/870214/ |
| 32 | 激光音效3 | Robo Click Shot UI | mikiko850 | Creative Commons 0 (CC0) | https://freesound.org/s/869753/ |
| 33 | 激光音效4 | Lasers, gun, blaster, pulse-rifle, laser, heavy, designed, synth, patch, vital | Oldome | Creative Commons 0 (CC0) | https://freesound.org/s/861535/ |
| 34 | 激光音效5 | Robot Blaster Gun Sounds | mikiko850 | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/851166/ |
| 35 | 激光音效6 | Laser Gun 01 | mrspivey | Creative Commons 0 (CC0) | https://freesound.org/s/805193/ |
| 36 | 星斗场敲铃音效 | Boxing Bell Signals | Mateusz_Chenc | Creative Commons 0 (CC0) | https://freesound.org/s/520998/ |
| 37 | 胜利欢呼 | WALLA Ballpark Cheer William Tell Overture Organ | AshFox | Attribution 3.0 (CC BY 3.0) | https://freesound.org/s/191915/ |
| 38 | 板砖下落音效 | cartoon-long-throw.wav | copyc4t | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/482735/ |
| — | （补充条目） | cartoon_siren_whistle_001.wav | soundscalpel.com | Attribution 3.0 (CC BY 3.0) | https://freesound.org/s/110390/ |
| 39 | 星斗场击飞音效 | Acme Siren.wav | applauseav | Creative Commons 0 (CC0) | https://freesound.org/s/331610/ |
| 40 | 星斗场天空战斗音效 | Dribble Glitxxch Cheese Beat 128bpm | CVLTIV8R | Creative Commons 0 (CC0) | https://freesound.org/s/811753/ |
| 41 | 星斗场深海战斗音效 | verttkey Looop (trip hop) 108bpm | CVLTIV8R | Creative Commons 0 (CC0) | https://freesound.org/s/811820/ |
| 42 | 星斗场魔怪舞会版本 bgm | robotweed trickbeat 92bpm | CVLTIV8R | Creative Commons 0 (CC0) | https://freesound.org/s/810318/ **（未打包）** |
| 43 | 星斗场强敌 bgm2 | BoomBoom Perc Loop (trip hoppy) 165bpm | CVLTIV8R | Creative Commons 0 (CC0) | https://freesound.org/s/806076/ **（未打包）** |
| 44 | 星斗场活动 bgm | Trip Hop Key Beat Loop in A Maj 143bpm | CVLTIV8R | Creative Commons 0 (CC0) | https://freesound.org/s/803581/ （用于 `arena/bgm_snow.ogg`） |
| 45 | 星斗场击飞落地音效 | thud.wav | xggw | Creative Commons 0 (CC0) | https://freesound.org/s/339114/ |
| 46 | 投骰子音效 | Dice Rolling on Table | Flem0527 | Creative Commons 0 (CC0) | https://freesound.org/s/629982/ |
| 47 | 骰点结果音效 | GASP_Chimes_Success_4.wav | Rob_Marion | Creative Commons 0 (CC0) | https://freesound.org/s/541985/ |
| 48 | 好事件音效 | GoodResult.wav | unadamlar | Creative Commons 0 (CC0) | https://freesound.org/s/341985/ |
| 49 | 进入星斗场激光音效 | Scifi Laser Gun Firing | TannerSound | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/495054/ |
| 50 | 使用效果牌音效 | Magical UI Selection Stinger - Mysterious Fantasy Game SFX | TommasoMotteran | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/875968/ |
| 51 | 技能音效 | Mystic Rune Stinger – Viking Percussion Magic | TommasoMotteran | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/868220/ |
| 52 | 进入星斗场呼啸声 | Woosh | cb9382 | Creative Commons 0 (CC0) | https://freesound.org/s/873897/ |
| 53 | 科技体系筹码开启音效 | ELECArc_Sparking Electricity Bed | harrisonlace | Creative Commons 0 (CC0) | https://freesound.org/s/871766/ |
| 53 | 星斗场下界 bgm | Synth Arpeggio Loop with Drums | JonathanArcher | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/860089/ |
| — | （补充条目） | Clicky Sub Kick Drum | TheEndOfACycle | Creative Commons 0 (CC0) | https://freesound.org/s/673512/ |
| — | （补充条目） | CocaCola.wav | potsunen | Creative Commons 0 (CC0) | https://freesound.org/s/518070/ |
| — | （补充条目） | GB's Jazz Sidestick | tripjazz | Creative Commons 0 (CC0) | https://freesound.org/s/511144/ |
| — | （补充条目） | Triangle (triangle3_hit_p.wav) | sgossner | Creative Commons 0 (CC0) | https://freesound.org/s/375577/ |
| — | （补充条目） | acoustic snare.wav | KEVOY | Creative Commons 0 (CC0) | https://freesound.org/s/82249/ |
| 54 | 硬币掉落音效 | coin 1.wav | robbeman | Creative Commons 0 (CC0) | https://freesound.org/s/495643/ |
| 55 | 硬币消耗音效 | coin 3 | arseniiv | Creative Commons 0 (CC0) | https://freesound.org/s/257347/ |
| 56 | 硬币消耗音效2 | Coin Drop 88 | StownHoolugan | Creative Commons 0 (CC0) | https://freesound.org/s/864314/ |
| 57 | 硬币消耗音效3 | PVC Pipe Spill | ShawnyBoy | Creative Commons 0 (CC0) | https://freesound.org/s/166042/ |
| 58 | 金币消耗音效 | Pieces falling on wood table | mateusboga | Creative Commons 0 (CC0) | https://freesound.org/s/264604/ |
| 59 | 路障音效2 | Furball, Hairball, Fluffball (๑˃̵ᴗ˂̵) | LilMati | Creative Commons 0 (CC0) | https://freesound.org/s/453089/ |
| 60 | 事件弹出弹入音效 | Cartoon, Drowning 03.wav | LilMati | Creative Commons 0 (CC0) | https://freesound.org/s/702804/ |
| 61 | 闪避音效 | Retro, Legendary Jump.wav | LilMati | Creative Commons 0 (CC0) | https://freesound.org/s/523771/ |
| 62 | 传送音效3 | Synth Power Change | qubodup | Attribution 4.0 (CC BY 4.0) | https://freesound.org/s/211997/ |
| 63 | 闪避音效5 | Retro, Slipping | LilMati | Creative Commons 0 (CC0) | https://freesound.org/s/495646/ |
| 64 | 骰6底音 | Woosh_Anime 5 | CAT-FOX_ALEX | Creative Commons 0 (CC0) | https://freesound.org/s/879256/ |
| 65 | 技能冷却完备音效 | magic-sound | SkySpeira | Creative Commons 0 (CC0) | https://freesound.org/s/714261/ |
| 66 | 骰6声 | success_bell | MLAudio | Creative Commons 0 (CC0) | https://freesound.org/s/511484/ |

**注**：`需署名音效.txt` 原文第 1 行已注明「其中不止 CC0，含有 Attribution 4.0 International 等其他协议，
使用时需转到对应页面确认」。上表 CC BY / Attribution 类条目均给出**作者 + 来源链接 + 许可类型**，
满足 CC BY 的署名要求；CC0 条目（不要求署名）亦列出以便追溯。

### Kenney UI Pack (2.0) 界面音效（CC0 1.0）

- **来源**：Kenney `UI Pack (2.0)`（官方页：https://kenney.nl/assets/ui-pack，随包 `License.txt` 标明 `Creation date: 12-06-2024`）
- **作者**：Kenney（`www.kenney.nl`）
- **许可证**：**Creative Commons Zero (CC0 1.0)**（https://creativecommons.org/publicdomain/zero/1.0/）
  —— CC0 1.0 不要求署名，此处仍规范登记原文件名、仓库路径与哈希以便追溯来源。

| 用途 | 音效事件（`sounds.json`） | 原文件名（Kenney `UI Pack (2.0)`） | 仓库路径 | SHA-256（与原文件逐字节一致） |
|---|---|---|---|---|
| 卡牌商店卡牌出场翻面音效 | `dice_game:ui_card_flip` | `Sounds/switch-b.ogg` | `src/main/resources/assets/dice_game/sounds/ui/card_flip.ogg` | `F2ED0B3B5AD7662F0900D3CA5DB81F314AF6BF4583802874D308656BA31DE1AD` |
| 筹码商店筹码刷出翻面音效 | `dice_game:ui_chip_flip` | `Sounds/tap-a.ogg` | `src/main/resources/assets/dice_game/sounds/ui/chip_flip.ogg` | `F74C1334C0C1AB9EC69F3DD723611A8EB89A2630DF6C3760DEE3B09413370C83` |

---

## 图像素材：Kenney 免费素材包（CC0）

- **来源**：Kenney（https://kenney.nl/）免费素材包，三个来源包：
  `像素游戏平台（Pixel Platformer）`、`kenney_ui-pack-pixel-adventure`、`桌游素材包（Board Game pack）`
- **许可证**：**CC0 1.0 Universal（公有领域）** —— 各包内附 `License.txt` 实测均为 CC0；
  CC0 **不要求署名**，此处仍登记以便追溯来源。
- **本项目实际落地文件**（与来源 PNG 逐字节一致，sha256 已核对；位置 `assets/dice_game/textures/`）：

| 包内文件 | 来源 |
|---|---|
| `block/dice_bottom.png` | `免费素材/像素游戏平台/Tiles/tile_0025.png` |
| ~~`gui/shop/banner_l.png` / `banner_m.png` / `banner_r.png`~~ | `kenney_ui-pack-pixel-adventure/.../tile_0083.png` / `tile_0084.png` / `tile_0085.png`（**2026-12-06 已随死图清理删除**，未再随包分发） |
| ~~`gui/shop/btn_blue.png` / `btn_green.png` / `btn_red.png`~~ | 同上 `Large tiles/tile_0022.png` / `tile_0021.png` / `tile_0020.png`（**2026-12-06 已随死图清理删除**，未再随包分发） |
| `gui/skill/timer_0.png` / `timer_100.png` | `桌游素材包/PNG/Default (64px)/timer_0.png` / `timer_100.png` |

- **2026-11-21 新增（本轮）**：`gui/chip/bar/` 下的胶囊进度条 9 张
  （`back_left|mid|right`、`yellow_left|mid|right`、`blue_left|mid|right`，9×18 / 18×18 / 9×18）
  复制自 `rpg拓展包/PNG/barBack_horizontal*`、`barYellow_horizontal*`、`barBlue_horizontal*`。
- **注**：仅「逐字节相同」的文件可确证；改色/裁切过的派生图未纳入本表。

---

## 位图字体素材：荆南波波黑 Bold 1.710（SIL OFL 1.1）

2026-12-08 起，`assets/dice_game/textures/font/{hp,dmg,dice,dicew}/` 内的全部星斗场数值位图 PNG（41 张）
统一使用开源字体 **荆南波波黑 Bold（KN Bobohei Bold，版本 1.710）** 经本地脚本
`tools/gen_open_fonts.py`（4× 超采样抗锯齿 + 程序化圆形描边）生成；**不随包分发任何 `.ttf` 原字体文件**。

| 项目 | 内容 |
|---|---|
| 字体名称 | 荆南波波黑 Bold（`KN Bobohei` Bold，Version 1.710，文件 `KNBobohei-Bold.ttf`） |
| 版权与作者声明（摘自上游 `OFL.txt`） | `Copyright 2023 The Bobohei Project Authors (https://github.com/NightFurySL2001/KNMaiyuan)` |
| 许可证 | **SIL Open Font License 1.1（OFL-1.1）** |
| 官方来源 | https://github.com/NightFurySL2001/KNMaiyuan |
| 随包保留的上游许可全文 | `META-INF/licenses/jingnan-bobohai-OFL.txt`（上游 `OFL.txt` 原文，4,393 B） |
| 上游 TTF SHA-256 | `4D641BD7885BED7E32EB823723C93259D9678923C4606803FA96D080AF465825` |
| 本项目落地目录与文件数 | `textures/font/hp/`（`0..9.png`，10 张，生命/能量/倒计时）、`dmg/`（`-.png`、`0..9.png`，11 张，伤害/追击伤害）、`dice/`（10 张，攻防/骰面黑字白描边）、`dicew/`（10 张，110×120 纯白轮廓） |

- **合规说明**：SIL OFL 1.1 明确允许将字体渲染成图像/位图并嵌入商业或开源软件随包分发，无需将项目本身改为 OFL，且不触发保留字体名称（RFN）冲突（未修改或再分发字体软件本体）。生成脚本 `tools/gen_open_fonts.py` 强制显式传 `--font` 并在写入前核验上游 TTF 的 SHA-256。
- **历史替换说明**：原 2026-11-24 接入的 Google Fonts 开源字体（Lilita One / Anton / Baloo 2 ExtraBold，均为 SIL OFL 1.1）对应的 41 张 PNG 已于 2026-12-08 全量替换为上述荆南波波黑 Bold 1.710 渲染产物；`dicenum/`（11 张）与 `dice2/`（10 张）已于 2026-12-07 移除，未再随包分发。

---

## 位图字体素材：Kenney Future（采用官方 CC0 发布来源）

`assets/dice_game/textures/font/dice_kf/`（`0..9.png`，10 张，72px 统一高度、
金黄→橙红渐变 + 深色描边）由 `tools/gen_kenney_future_dice.py` 渲染，
用于地块骰的单骰 / 双骰骰面与总和；**不随包分发 `.ttf` 原字体文件**。

### 官方来源与使用依据（2026-12-07 核验）

| 项目 | 内容 |
|---|---|
| 字体 | Kenney Future（Regular，PostScript 名 `Kenney-Future`，Version 1.0；不是 Narrow） |
| 作者 / 版权 | Kenney（https://kenney.nl/），`Copyright Kenney 2013` |
| 官方素材页 | https://kenney.nl/assets/kenney-fonts （明确标示 **CC0 License**） |
| 官方包内文件 | `Fonts/Kenney Future.ttf`，34,116 B |
| 官方包许可 | 根目录 `License.txt`：`Font package (free)`、`Created/distributed by Kenney (www.kenney.nl)`、`License: (Creative Commons Zero, CC0)` |
| 许可全文 | https://creativecommons.org/publicdomain/zero/1.0/ |
| 随包保留的上游声明 | `META-INF/licenses/kenney-fonts-LICENSE.txt`（从官方下载包原样保留） |
| 官方字体 SHA256 | `bd36e536cc26672bdba652547494a4877f2a446329bb7141840d9cd73bceffc2` |
| 核验时下载包 SHA256 | `4e69a86eef3cd47e9d8207413868cd08bcddeb2dae4047dbd10362e2a7a16bac` |

上游包内声明另明确写明：

> This content is free to use in personal, educational and commercial projects.
>
> Support us by crediting (Kenney or www.kenney.nl), this is not mandatory.

官方 FAQ https://kenney.nl/support 亦说明素材页资产以 CC0 发布，并以素材页及随包许可为依据。
本项目采用上述**官方字体包的 CC0 发布许可**；署名虽非 CC0 强制要求，仍保留以便追溯。

### 原有来源差异与复现约束

- 先前本地 `UI包/Font/Kenney Future.ttf` 为 34,160 B，SHA256 `7a55b07f5968fac872648a7c5e959bd2b93e06f63153b585d56e4d5298ddff61`，
  **与官方字体不是同一文件**，不再作为生成脚本的默认来源，也未覆盖用户的原始素材。
- 已使用上述官方字体及相同生成算法完整重渲染 `0..9.png`，**10/10 与现有 PNG 逐字节一致**
  （包括渐变、描边、阴影与尺寸）。因此当前数字素材可由已核验的官方 CC0 来源完整复现，外观无需更换。
- 生成脚本必须显式传 `--font`，并在任何输出写入前核对官方 TTF 的 SHA256；
  `--output-dir` 可指向临时目录作复现校验。不同版本／Narrow／原本地文件会被拒绝，上游更新必须重新审核。
- **保留事实**：官方 TTF 的 `name` 表 ID 13/14 仍写有 **CC BY-SA 3.0**
  （http://creativecommons.org/licenses/by-sa/3.0/ ），与先前本地 TTF 相同。
  本次依据官方字体包明确的 CC0 发布声明选定来源，**并非作者的单独书面回复，也未联系作者**；
  不推断这些元数据为何不同，也不以「只分发 PNG」作为不适用 ShareAlike 的理由。
- 以上核验仅覆盖本项目使用的数字 `0–9` 与所列官方文件，不把结论扩大到其他来源字体或未核验字形。

---

## Touhou Little Maid（车万女仆）

- **许可证**：**MIT / CC BY-NC-SA 4.0**（实测取证：测试 jar
  `星光派对测试版/mods/[车万女仆] touhoulittlemaid-1.5.3-neoforge+mc1.21.1.jar` 内
  `META-INF/neoforge.mods.toml` 的 `license = "MIT / CC BY-NC-SA 4.0"`）
- **作者**：TartaricAcid, Snownee, Succinum, Pajinyi, Zhi_Ban, CrystalizedSun, Foky, ZeniCrow, Paulzzh, Yuriscat, Lappland162
- **credits**：Verclene, ZUN
- **仓库**：https://github.com/TartaricAcid/TouhouLittleMaid
- **modId**：`touhou_little_maid`

**本项目对车万女仆的接口方式（仅反射/字符串判类，不含任何代码或素材复制）：**

- 通过 **反射 / 字符串类名判断** 识别乘客是否为女仆：统一比较类全名
  `com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid`
  （见 `entity/YouthMountEntity.java#isTouhouMaid` 与 `entity/MaidPassengerDamageImmunity.java#isTouhouMaid`），
  走 `getClass().getName()` 逐级比名，**不使用 `instanceof` 直接引用其类型**。
- **未 `import` 其任何类、未复制其任何代码/素材**（Java import、class 分发均为零）。
- **`mods.toml` 未声明对 `touhou_little_maid` 的依赖**（既非 required 也非 optional 硬依赖）——
  即未安装女仆时本模组照常工作，女仆相关兼容分支自动失效。
- 后座兼容算法（`getPassengerAttachmentPoint` 的座位偏移思路）为**阅读其字节码后自写实现**，
  代码与资源均为本项目自有，未复制其 `EntityBroom` / `EntityMaid` 等类内容。

---

## Automobility（飞车奇匠）

- **许可证**：MIT License
- **版权**：Copyright (c) FoundationGames
- **仓库**：https://github.com/FoundationGames/Automobility
- **本地参考**：`星光派对测试版/mods/[飞车奇匠] automobility-0.5.0.h+1.21.1-neoforge.jar`（1.21.1 NeoForge 版本，反编译参考）

**借鉴内容**（仅**架构思路与参数对齐**，未使用任何 Automobility 代码 / 模型；**贴图复制见下方「素材复制」**）：

- `entity/YouthMountEntity.java`（技能卡「role_17 青春少女」坐骑）：
  - **玩家输入同步链路**：参考其 `LocalPlayerMixin` + `AutomobileEntity#provideClientInput` + `isControlledByLocalInstance` 的设计 —— 「客户端读 WASD 输入 → 变化时才向服务端同步 → 物理在客户端权威运行 → 服务端跟随」。本项目用 NeoForge 1.21.1 对应 API 重写（复用原版 `ServerboundMoveVehiclePacket`），未复制其 Mixin / 网络包代码。
  - **爬坡能力**：其 `AutomobileEntity#maxUpStep()` 返回车轮尺寸（默认轮 `size = 1.05`）；本项目 `YouthMountEntity.maxUpStep()` override 为 `1.05`，仅**参数对齐**其默认轮值，让载具能跨 1 格台阶。未复制其车轮系统。
  - 载具的加速度 / 摩擦 / 转向 / 重力手感为**本项目自研**，未采用其 `calculateAcceleration` 等具体公式。

**★ 素材复制④：引擎音（2026-11-21 定稿为仅用铜）**：本项目复制使用 Automobility 的引擎音效，
最终**只保留铜引擎**一个（用户试听后选定）：

| 本项目路径 | 说明 |
| --- | --- |
| `assets/dice_game/sounds/mount/copper_engine.ogg` | 铜引擎（**唯一保留**，循环播放） |

- 注册：`DiceGameMod.SND_MOUNT_ENGINE`（键名 `mount_engine`），音效表条目在
  `assets/dice_game/sounds.json`。
- 播放：客户端循环音 `client/entity/YouthMountEngineSound`（`isLooping()=true`），
  固定使用本音；`pitch = 0.7 + 0.9·clamp(speed/MAX_SPEED,0,1)`；有人骑就响，
  下马（连续 20 tick 无乘客）即停。
- **曾经**实现过「6 选 1 试听切换」（stone/copper/iron/gold/diamond/creative 六个 SoundEvent +
  `engineSoundFor()` + `MountEngineConfig` 配置 + 选择器界面引擎音条）。用户选定铜之后，
  该机制**已整体删除**：其余 5 个 ogg 与 `sounds.json` 里对应的 5 个键均已移除，
  只留铜引擎；代码里也不再有切换逻辑与配置文件。
- 音频文件为 Automobility 原版素材复制，**MIT**（Copyright (c) FoundationGames），
  按 MIT 要求保留版权声明（即本条与本文件随 jar 分发）。
- **许可依据**：Automobility 为 MIT（`license="MIT"`，jar 内 `LICENSE` 为标准 MIT 全文，Copyright (c) FoundationGames），
  MIT 明确允许复制、修改、再分发，**义务是保留版权声明**。
- **本项目履行的义务**：① 本条声明即版权署名；② 根目录 `LICENSE` 与本文件随 jar 分发。
- **改动说明**：仅做文件重命名，未改动原图像素结构与尺寸；未复制其任何 `.java` 代码。
  本项目的这 4 张 PNG 与其原版**逐字节一致**（sha256 已核对：`0629849053225304` / `2FBA6321584F3B8C` /
  `B996DD8A54404513` / `4533C86D4A7C8BFF`）。
- **★ 盒式 UV 采样（2026-11-20 修正）**：这批贴图是**盒式 UV 图集**——火焰美术占 x 0..7、y 9..15，
  横向是 **4 条各 2px 宽的独立火苗竖条**（分别对应立方体的 +X / -X / +Y / -Y 四个侧面，与
  Automobility `automobile_exhaust_fumes/main.json` 的 `2×14×2` 立方体 UV 展开一一对应）。
  本项目渲染时**每个侧面各取自己那一列 2px**（`u` 步进 0.125），而非把整块 8px 压到一个面上。
- **★ 蓝火为运行时染色，非独立贴图（2026-11-20）**：原先派生过 4 张蓝版 PNG
  （`exhaust_flame_blue_0..3.png`，R/B 通道互换），现已**全部删除、不再随包分发**。
  蓝火（速度 > 1.2）改为在运行时由 jar 内那 4 张原版橙贴图经 `NativeImage` 做 R/B 通道互换、
  注册成 `DynamicTexture` 得到蓝帧，再叠一层冷蓝顶点色 tint；jar 内始终只有 Automobility 的
  这一套橙贴图。之所以不用「直接给橙贴图乘蓝色顶点色」：1.21.1 的
  `rendertype_entity_translucent_emissive` 着色器是 `color *= vertexColor`（乘算），而橙贴图主体像素
  蓝通道恒为 0，乘任何系数仍是 0，出不来蓝，故必须先换通道。

**合规结论**：MIT 许可证宽松，允许参考与再实现，也允许复制其贴图素材；本项目**未复制** Automobility 的代码，
仅借鉴「输入同步分层」架构思路与「爬坡 = 车轮尺寸」的参数值，**复制了 4 张排气管火焰贴图**（已按 MIT 保留版权声明）。

---
## Create: Rail Grinding（机械动力附属：轨道滑行）

- **许可证**：MIT License
- **版权**：Copyright (c) Juni Knytt
- **仓库**：https://github.com/JuniKnytt/CreateRailGrinding
- **本地参考**：`自用/mods/createrailgrinding-1.2.1.jar`（1.21.1 NeoForge 版本，反编译参考）

**借鉴内容**（仅**速度曲线算法思路**，未使用其任何代码 / 贴图 / 模型）：

- `entity/YouthMountEntity.java`（技能卡「role_17 青春少女」坐骑）：**潜能冲刺的「速度峰值 + 平滑回落」曲线**参考其 `RailGrindClientMotion` 的 `CORRECTION_RATE`（逐 tick 向目标速度插值逼近的速率）思想。本项目实现为「冲刺当帧瞬时拔高速度上限至 `MAX_SPEED×3`，随后 24 tick 内按指数 `DASH_DECAY^elapsed`（0.85）平滑泄回正常上限」—— 仅为自研的指数衰减曲线，未复制其任何滑行 / 轨道 / 蓄力跳逻辑与代码。

**合规结论**：MIT 许可证宽松，允许参考与再实现；本项目**未复制** Create: Rail Grinding 的代码或美术资源，仅借鉴「速度向目标平滑插值」这一通用算法思想，属许可允许的合理参考范畴。

---
## 编译期依赖说明（不分发）

为在本机 `javac` 构建链中解析 `com.simibubi.create.*` 符号，构建缓存目录
`build/moddev/artifacts/` 下会存在以下 jar（**不进入本模组的分发产物**，
已被 `.gitignore` 的 `build/` 规则排除）：

| jar | 用途 | 许可 |
|---|---|---|
| `create-1.21.1-6.0.10.jar` | Create 本体 | MIT / ARR（见上） |
| `flywheel-neoforge-1.21.1-1.0.6.jar` | Create 的渲染后端 | MIT |
| `ponder-neoforge-1.0.82+mc1.21.1.jar` | `net.createmod.catnip.*` | MIT |
| `Registrate-MC1.21-1.3.0+67.jar` | `com.tterrag.registrate.*` | LGPL-2.1 |

这些 jar 由 `tools/fetch_compat_jars.ps1` 从本机 Minecraft 实例的 `mods/` 目录
（或 Create jar 内嵌的 `META-INF/jarjar/`）补齐，**仅用于编译**，不会被打包进
`dice_game-*.jar`。已通过 `jar` 内容扫描验证：产物内
`com/simibubi`、`dev/engine_room`、`net/createmod`、`com/tterrag` 匹配数均为 **0**。

---

## 未安装 Create 时的行为

本模组的 Create 联动代码全部隔离在 `com.besson.dice_game.compat.create` 包内，
且只在 `LoadingModList` 确认 Create 已加载时才实例化
（见 `compat/CompatManager#register`）。

未装 Create 时：

- 联动类**永远不会被加载**，不会出现 `NoClassDefFoundError`
- 「曲柄」筹码**不会注册**，创造模式页签里看不到它
- 「永动曲柄」方块**不会注册**
- 其余 54 枚筹码与所有原有功能不受影响

---

## 变更记录
| 日期 | 变更 |
|---|---|
| 2026-11-15 | 首次创建。新增「永动曲柄」方块与「曲柄」联动筹码，记录 Create 双许可边界与素材引用方式。 |
| 2026-11-16 | 新增 Artifacts（奇异饰品，MIT）章节：方块值的 HUD 布局与「创造模式不消耗」语义借鉴自其「氦气火烈鸟」。记录未复制代码/素材的事实与合规结论。 |
| 2026-11-16 | 补齐 MoesTweaks / Iron's Spells / Relics / Traveler's Backpack / Caelus / Tweakeroo / time-in-a-bottle 七个联动参考章节；新增「音频素材（Audio Credits）」15 条 CC BY 署名；Create 物品模型改单行紧凑格式以消除与 Create `hand_crank.json` 的逐字节相同，并记录改前改后 sha256。本文件随 jar 分发（见 `META-INF/THIRD_PARTY_LICENSES.md`）。 |
| 2026-11-16 | 补齐最后两项缺口：新增「L2 家族（L2Library / L2MenuStacker / L2Hostility / L2Complements）」与「暮色森林（Twilight Forest）」两个 LGPL-2.1 章节（各 jar 的 `license` 字段实测取证；含 L2Hostility 无工作台功能的全量扫描结论、`dev.xkmc.*` import = 0、部署 jar 常量池引用 = 0）。同时 `ChipBenchClient` 的反射 `hoveredSlot` 改为公开方法 `getSlotUnderMouse()`（行为不变，删 44 行）。 |
| 2026-11-16 | 新增 MaidUseHandCrank（女仆摇曲柄，MIT / 素材 CC BY-NC-SA 4.0）章节：摇柄筹码「应力由摇动者写入方块实体」的架构思路参考（`lastCapacityProvided` 同步、注入点选 `KineticBlockEntity.calculateAddedStressCapacity`）。功能尚未实装，仅声明调研依据；未使用其任何代码或素材。同时「通用」体系颜色由粉紫 `0xE775CE` 改为灰 `0x9E9E9E`。 |
| 2026-11-18 | 新增 Automobility（飞车奇匠，MIT）章节：技能卡 role_17 青春少女坐骑的「客户端输入同步到服务端」架构思路参考其 LocalPlayerMixin + provideClientInput 分层；物理公式自研，未复制代码/美术资源。 |
| 2026-11-18 | 更新 Automobility 章节（补 1.21.1 NeoForge jar 参考、客户端权威 isControlledByLocalInstance、maxUpStep=1.05 爬坡参数）；新增 Create: Rail Grinding（MIT）章节（冲刺速度峰值平滑回落借鉴 CORRECTION_RATE 插值思想）。 |
| 2026-11-18 | 更新 Tweakeroo 章节：补别名 **Tweakerge**（Tweakeroo 的 1.21.1 NeoForge 移植版，包名仍 `fi.dy.masa.tweakeroo`，作者 TexTrue / CagayakeGirls 移植、masa 原作者，许可证 LGPLv3 实测自 `tweakerge-0.4.3+mc1.21.1.jar` 的 `mods.toml`）；明确万用工具 `DISABLE_BLOCK_BREAK_COOLDOWN` 功能在 Tweakeroo 原版与 Tweakerge 中均存在，本项目仅参考该功能思路、未复制代码。 |
| 2026-11-20 | **发布合规补齐（B 方案）**：① 首段新增「本项目自身许可范围」——**代码 MIT、自有美术素材/音频 ARR**（音频按来源署名）；② `neoforge.mods.toml` 的 `license` 由 `All Rights Reserved` 改为 `MIT`；③ 新增根目录 `LICENSE`（MIT 全文 + 中英素材声明）并拷一份到 `META-INF/LICENSE` 随 jar 分发；④「音频素材」章节在保留原 15 条 CC BY 表的基础上，完整追加 `需署名音效.txt` 全 66 条清单（CC BY 完整署名 + CC0 列链接）；⑤ 新增 **Touhou Little Maid（车万女仆）** 章节：实测其 jar `mods.toml` 许可为 `MIT / CC BY-NC-SA 4.0`，注明本项目仅反射/字符串判类兼容、未 import/复制代码素材、mods.toml 未声明依赖。 |
| 2026-11-20 | 更新 Automobility 章节：**新增素材复制声明** —— 复制其 4 张排气管火焰贴图 `textures/entity/automobile/exhaust/exhaust_flames_0..3.png`（MIT，Copyright (c) FoundationGames，保留版权声明）为本项目 `textures/particle/exhaust_flame_0..3.png`，用于摩托排气管的贴图粒子（`YouthExhaustFlameParticle` + `particles/youth_exhaust_flame.json`）；另派生出蓝版 `exhaust_flame_blue_0..3.png`（R/B 通道互换）同归 MIT。原「未复制美术资源」表述已同步更正。 |
| 2026-11-20 | 更新 Automobility 章节：**蓝火为运行时染色，非独立贴图** —— 派生的 `exhaust_flame_blue_0..3.png` 已全部删除、不再随 jar 分发；蓝火改为运行时由 jar 内那 4 张原版橙贴图经 `NativeImage` R/B 通道互换 + 注册 `DynamicTexture` 得到蓝帧，再叠冷蓝顶点色 tint。原因：1.21.1 `rendertype_entity_translucent_emissive` 为 `color *= vertexColor` 乘算，而橙贴图蓝通道恒 0，纯 tint 无法出蓝。jar 内仅保留 Automobility 原版 4 张橙贴图。 |
| 2026-11-20 | Automobility 章节**盒式 UV 采样修正**：那 4 张贴图是盒式 UV 图集（火焰占 x0..7/y9..15，横向 4 条各 2px 的独立火苗竖条，对应立方体 4 个侧面）。旧实现给每个面都采样整块 8px（u 0..0.5），等于把 4 条火苗压扁 4 倍糊在同一面；现改为每个侧面各取自己那一列 2px（u 步进 0.125），火苗恢复清晰单条。贴图本身与原版逐字节一致（sha256 已核对）。 |
| 2026-11-20 | Automobility 章节**新增素材复制②：漂移烟雾贴图** —— 复制其 `textures/particle/small_smoke_cloud.png`（MIT，Copyright (c) FoundationGames）为 `textures/particle/drift_smoke.png`，用于摩托甩尾漂移的轮胎烟雾粒子（`client/particle/YouthDriftSmokeParticle` + `particles/drift_smoke.json`）；粒子参数对齐其 `DriftSmokeParticle`（quadSize 0.6-rand*0.1、MAX_AGE 12tick、每 tick scale0.83 且 alpha=quadSize）。贴图与其原版逐字节一致（sha256 B00244896F3E1FF1…）。唯一实现差异：其 tick() 未调 super.tick() 会导致粒子永不销毁，本项目补上 super.tick()。排气管火星仍为原版 FLAME/SOUL_FIRE_FLAME，未变。 |
| 2026-11-20 | Automobility 章节**新增素材复制③：摩托音效** —— 复制其 `skid.ogg` 与 `copper_engine.ogg`（MIT，Copyright (c) FoundationGames）为 `sounds/mount/skid.ogg`、`sounds/mount/copper_engine.ogg`。漂移声在服务端 `updateServerDrift()` 判定生效时广播播放（开始必播 + 持续漂移每 10 tick 补一次，避免刷屏，且只在服务端播以免双重音）；引擎声为客户端循环 SoundInstance（`client/entity/YouthMountEngineSound` + `YouthMountEngineSoundManager`），有人骑就响，pitch = 0.7+0.9·clamp(speed/MAX_SPEED)（0.70~1.60），下马/实体移除/切维度即 stop。注册 `SND_MOUNT_SKID`/`SND_MOUNT_ENGINE`，音效表见 `assets/dice_game/sounds.json`。 |
| 2026-11-20 | Automobility 章节**新增素材复制④：6 种可选引擎音** —— 复制其 `stone/copper/iron/gold/diamond/creative_engine.ogg`（MIT，Copyright (c) FoundationGames）为 `sounds/mount/<材质>_engine.ogg`，供用户试听挑一个（默认 copper）。注册 `SND_MOUNT_ENGINE_*` 六个 SoundEvent + `engineSoundFor(材质)`；选择存 `config/dice_game/mount_engine.txt`（`client/target/MountEngineConfig`），界面在「选择器设置」（小键盘 6）底部「引擎音」按钮组，点击即时生效（管理器重建循环音实例）。旧的 `mount_engine`（copper）键保留，避免断引用。 |
| 2026-11-21 | **许可证口径改为「整包 MIT」**：根目录 `LICENSE` 删除「源码 MIT / 素材与音频 All Rights Reserved」的例外段，改为项目**全部内容**（源码 + 数据 + 美术素材 + 音频）统一 MIT；第三方素材仍按其来源许可（CC0 / CC BY / MIT）并保留署名。同步：`gradle.properties` 的 `mod_license` 由 `All Rights Reserved` 改为 `MIT`；`META-INF/LICENSE` 与根目录同源。<br>**数字订正**：音频说明由「39 个 ogg / 66 条清单」更正为「**41** 个 ogg（含 2 个 Automobility）/ **75** 条清单（1–66 编号，#53 重复；另 8 条无编号）」，并对包内无对应文件的 BGM（#12/#42/#43/#44）标注「未打包」。<br>**新增章节**：`## 图像素材：Kenney 免费素材包（CC0）`（3 个来源包、9 个已落地文件、2026-11-21 新增的 9 张胶囊进度条素材）。<br>**Create 涉及文件表**补 4 行（两个 Mixin + `CrankStressBonus` + `CrankStressTiers`）。 |
| 2026-11-24 | **位图字体全量合规替换（62 张 PNG）**：`assets/dice_game/textures/font/{hp,dmg,dice,dice2,dicew,dicenum}/` 全部使用 Google Fonts 开源字体（**Lilita One**、**Anton**、**Baloo 2 ExtraBold**，均为 **SIL OFL 1.1**）经 `tools/gen_open_fonts.py` 重新渲染替换；清理 `client/BitmapFont.java` 过时注释；新增 `## 位图字体素材：Google Fonts 开源字体（SIL OFL 1.1）` 章节登记作者、版权与来源链接。 |
| 2026-12-07 | **地块骰结果改用 Kenney Future 位图数字**：新增 `textures/font/dice_kf/`（`0..9.png`，10 张，72px 统一高度、金黄→橙红渐变 + 深色描边），由 `tools/gen_kenney_future_dice.py` 从 `免费素材/UI包/Font/Kenney Future.ttf` 渲染；`client/BitmapFont` 新增 `DICE_KF`、`client/dice/DiceRollAnimation` 的单骰骰面 / 双骰骰面 / 双骰总和全部改用该字体。同步删除死图 32 张：`gui/dice/result_0..10.png`（11 张）、`textures/font/dicenum/`（11 张）、`textures/font/dice2/`（10 张），并移除已零引用的 `BitmapFont.DICE_OUT` 与 `qm` 字形分支。新增 `## 位图字体素材：Kenney Future（授权口径待确认）` 章节：TTF `name` 表声明 **CC BY-SA 3.0**，与素材包外层 `License.txt` 的 **CC0** 不一致，已按最严口径登记署名并标注「发布前必须确认」。 |
| 2026-12-07 | **Kenney Future 官方来源核验**：改为采用 Kenney Fonts 官方 CC0 发布来源，记录包与 TTF 哈希、原样保留包内许可，官方字体生成的 10 张数字 PNG 与现有文件逐字节一致；生成工具增加显式字体路径、哈希门禁和临时输出目录。保留 TTF 内 BY-SA 元数据的事实及未联系作者的边界；首段许可范围同步已生效的根目录 MIT 声明，OFL 说明限于对应四组字体。 |
| 2026-12-08 | **星斗场数值位图字体统一替换为荆南波波黑 Bold 1.710（SIL OFL 1.1）**：使用已核验 SHA-256（`4D641BD7885BED7E32EB823723C93259D9678923C4606803FA96D080AF465825`）的上游 `KNBobohei-Bold.ttf` 经 `tools/gen_open_fonts.py` 重新 4× 超采样生成 `textures/font/{hp,dmg,dice,dicew}/` 共 41 张 PNG（`dice_kf/` 保持 Kenney Future 不动，不随 JAR 分发 `.ttf`）；随包新增 `META-INF/licenses/jingnan-bobohai-OFL.txt`；`BitmapFont` 增加 F3+T 资源重载清缓存，`ArenaScreen` 追击伤害浮字统一接入 `BitmapFont.DMG`。 |
| 2026-12-10 | **新增 Kenney `UI Pack (2.0)`（CC0 1.0）界面翻面音效 2 条**：复制 `Sounds/switch-b.ogg` → `assets/dice_game/sounds/ui/card_flip.ogg`（事件 `ui_card_flip`，卡牌商店卡牌出场翻面音效）与 `Sounds/tap-a.ogg` → `assets/dice_game/sounds/ui/chip_flip.ogg`（事件 `ui_chip_flip`，筹码商店筹码刷出翻面音效），作者 Kenney（`www.kenney.nl`），并在「音频素材」章节补充原文件名、仓库路径与 SHA-256 核验登记。 |
| 2026-12-11 | **彻底移除 YSM 联动桥与已停用的 `236236k` 测试动画条目**：删除「功夫酒狐（04_kongfu_fight，YSM 模型包）」章节及其 2026-11-20 变更行；`arena_kongfu.animation.json` 仅移除 `236236k` 条目，保留其余 8 条。澄清：星斗场爆回与 CA 动画系参考《街头霸王 6》杰米动作自研，与功夫酒狐/YSM 无关；未复制任何 YSM 模型或贴图。 |
| 2026-12-11 | **v1.0.0 正式发布前音频全量复核与文档同步**：实测核验 `assets/dice_game/sounds/` 全部 31 个 `.ogg` 均已替换为 Freesound（28 条，CC0 / CC BY 3.0 / CC BY 4.0）、Kenney UI Pack 2.0（2 条，CC0 1.0）与 Automobility（1 条，MIT），商业游戏解包残留为 0；修正 #44 标注为 `arena/bgm_snow.ogg` 并将本文件同步至仓库根目录 `THIRD_PARTY_LICENSES.md` 以随正式 JAR 分发。 |
