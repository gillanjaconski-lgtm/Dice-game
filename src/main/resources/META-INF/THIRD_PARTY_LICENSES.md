# 第三方许可与致谢声明（Third-Party Licenses & Credits）

本文件说明 **骰子游戏（`dice_game`）** 所使用的第三方资源、运行时联动模组以及设计参考的许可与署名信息。

**本项目自身许可范围：**

- **项目自有内容**：源代码、构建脚本、数据、自有美术与音频均采用 **MIT License**（见根目录 `LICENSE` / `META-INF/LICENSE`）。
- **第三方素材**：仍遵循各自原始许可，不因本项目采用 MIT 而改变其原有授权与署名要求。
- **第三方联动模组**：Create、Touhou Little Maid 等运行时可选联动模组均遵循其各自许可。

> **License Scope:** Project-owned code, scripts, data, art, and audio are licensed under the **MIT License**. Third-party assets and optional runtime integrations retain their respective licenses as listed below.

本文件随模组 JAR 一同分发（`META-INF/THIRD_PARTY_LICENSES.md`）。

---

## 一、第三方素材与代码复用（MIT / OFL / CC BY / CC0）

### 1. Create（机械动力）

- **项目**：Create
- **版权**：Copyright (c) The Create Team / The Creators of Create
- **来源**：https://github.com/Creators-of-Create/Create
- **许可**：代码部分（Java / `data/` / Mixin）为 **MIT License**；美术资源部分（`assets/`）为 **All Rights Reserved**。
- **使用说明**：
  - 本模组在 `com.besson.dice_game.compat.create` 包中通过公开 API 与 Mixin 与 Create（MIT 代码部分）进行可选联动。
  - **未复制任何 Create 美术资源**；相关方块与物品模型仅通过 Minecraft 资源系统的 `parent` 字段在运行时引用 Create 的模型。
  - 未安装 Create 时，联动模块不会加载，不影响本模组其他功能。

### 2. Automobility（飞车奇匠）

- **项目**：Automobility
- **版权**：Copyright (c) FoundationGames
- **来源**：https://github.com/FoundationGames/Automobility
- **许可**：**MIT License**
- **使用说明**：
  - 按 MIT 许可复用了以下素材资源（保留原作者版权声明）：
    - 引擎循环音效：`assets/dice_game/sounds/mount/copper_engine.ogg`
    - 漂移音效：`assets/dice_game/sounds/mount/skid.ogg`
    - 排气管火焰粒子贴图：`assets/dice_game/textures/particle/exhaust_flame_0..3.png`
    - 漂移烟雾粒子贴图：`assets/dice_game/textures/particle/drift_smoke.png`
  - 坐骑控制链路与爬坡高度参数亦参考了其设计思路，相关代码均为本项目独立实现。

### 3. 音频素材（Freesound.org — CC BY 3.0 / CC BY 4.0）

本项目部分音效来自 [freesound.org](https://freesound.org)，经剪辑与格式转码后使用，原许可与作者归属不变：

| 用途 | 音效名称 | 作者 | 许可 | 来源 |
|---|---|---|---|---|
| 筹码出金音效 | Menu confirm, synth (Bright & Punchy Rhythm Game Sounds) | packsmithy | CC BY 4.0 | https://freesound.org/s/876711/ |
| 进入星斗场音效 | Coin insert or collecting item | AceOfSpadesProduc100 | CC BY 4.0 | https://freesound.org/s/341629/ |
| 攻击-重击 | tmnt_2012_donnie_bo_staff_hit_sound_FINAL_01182025_COMPRESSED_VERSION_distorted_05032026 | Artninja | CC BY 4.0 | https://freesound.org/s/852741/ |
| 攻击-重击（原始版） | tmnt_2012_donnie_bo_staff_hit_sound_FINAL_01182025 | Artninja | CC BY 4.0 | https://freesound.org/s/785702/ |
| 敲铃声 | The bells of Parrocchia S. Giovanni Battista, Sperlinga, Sicily | iainmccurdy | CC BY 4.0 | https://freesound.org/s/876506/ |
| 花钱音效 | Coins falling onto a table | Alienguy500 | CC BY 4.0 | https://freesound.org/s/859197/ |
| 敲铃音效 | Singing Bowl Hit | Clearwavsound | CC BY 3.0 | https://freesound.org/s/541036/ |
| 激光音效 | Robot Blaster Gun Sounds | mikiko850 | CC BY 4.0 | https://freesound.org/s/851166/ |
| 胜利欢呼 | WALLA Ballpark Cheer William Tell Overture Organ | AshFox | CC BY 3.0 | https://freesound.org/s/191915/ |
| 板砖下落音效 | cartoon-long-throw.wav | copyc4t | CC BY 4.0 | https://freesound.org/s/482735/ |
| 汽笛音效 | cartoon_siren_whistle_001.wav | soundscalpel.com | CC BY 3.0 | https://freesound.org/s/110390/ |
| 进入星斗场激光音效 | Scifi Laser Gun Firing | TannerSound | CC BY 4.0 | https://freesound.org/s/495054/ |
| 使用效果牌音效 | Magical UI Selection Stinger - Mysterious Fantasy Game SFX | TommasoMotteran | CC BY 4.0 | https://freesound.org/s/875968/ |
| 技能音效 | Mystic Rune Stinger – Viking Percussion Magic | TommasoMotteran | CC BY 4.0 | https://freesound.org/s/868220/ |
| 星斗场下界 BGM | Synth Arpeggio Loop with Drums | JonathanArcher | CC BY 4.0 | https://freesound.org/s/860089/ |
| 传送音效 | Synth Power Change | qubodup | CC BY 4.0 | https://freesound.org/s/211997/ |

- CC BY 3.0 许可全文：https://creativecommons.org/licenses/by/3.0/
- CC BY 4.0 许可全文：https://creativecommons.org/licenses/by/4.0/
- *注：本项目其余来自 Freesound.org 的音效均采用 **CC0 1.0（公有领域）** 许可，不要求署名。*

### 4. Kenney 免费素材包（CC0 1.0）

- **作者 / 来源**：Kenney（https://kenney.nl/）
- **许可**：**Creative Commons Zero (CC0 1.0)**（https://creativecommons.org/publicdomain/zero/1.0/）
- **使用范围**（CC0 不强制要求署名，此处致谢并登记来源）：
  - **UI Pack (2.0)**（https://kenney.nl/assets/ui-pack）：界面翻面音效 `sounds/ui/card_flip.ogg`（原 `switch-b.ogg`）、`sounds/ui/chip_flip.ogg`（原 `tap-a.ogg`）。
  - **Pixel Platformer / Board Game Pack / RPG Urban & UI Pack**：方块贴图 `block/dice_bottom.png`、计时器图标 `gui/skill/timer_0.png` / `timer_100.png`、胶囊进度条 `gui/chip/bar/*.png`。
  - **Kenney Fonts — Kenney Future**（https://kenney.nl/assets/kenney-fonts）：用于预渲染地块骰数字位图 `textures/font/dice_kf/0..9.png`（不随包分发 `.ttf` 原字体文件；官方包许可声明随包保留于 `META-INF/licenses/kenney-fonts-LICENSE.txt`）。

### 5. 位图字体素材：荆南波波黑 Bold 1.710（SIL OFL 1.1）

- **字体**：荆南波波黑 Bold（`KN Bobohei` Bold，Version 1.710）
- **版权**：Copyright 2023 The Bobohei Project Authors (https://github.com/NightFurySL2001/KNMaiyuan)
- **许可**：**SIL Open Font License 1.1 (OFL-1.1)**（上游许可全文随包保留于 `META-INF/licenses/jingnan-bobohai-OFL.txt`）
- **使用范围**：用于预渲染星斗场数值位图 PNG（`textures/font/{hp,dmg,dice,dicew}/`），**不随包分发 `.ttf` 字体文件**。

---

## 二、可选运行时兼容

### Touhou Little Maid（车万女仆）

- **作者**：TartaricAcid 等（https://github.com/TartaricAcid/TouhouLittleMaid）
- **许可**：MIT / CC BY-NC-SA 4.0
- **说明**：本模组通过反射与类名匹配提供坐骑乘客的可选兼容，未引入或复制其任何代码与美术资源，也不强制依赖该模组。

---

## 三、设计思路参考与致谢

以下模组为本项目的部分交互体验、手感或机制提供了设计灵感。**本项目未复制下列模组的任何源代码或美术资源**，相关功能均为独立编写。如版权方认为存在任何不妥之处，欢迎联系我们，我们将第一时间调整。

- **Artifacts（奇异饰品）**（ochotonida，MIT，https://github.com/ochotonida/artifacts）：参考了「氦气火烈鸟」的 HUD 布局与创造模式不消耗的交互设计。
- **MoesTweaks**（MoePus，MIT，https://github.com/MoePus/MoesTweaks）：参考了多段跳的交互语义。
- **Iron's Spells 'n Spellbooks**（Iron431，All Rights Reserved，https://github.com/iron431/Irons-Spells-n-Spellbooks）：参考了冲刺技能的位移手感设计。
- **Relics（遗物）**（Octo-Studios，All Rights Reserved，https://github.com/Octo-Studios/relics）：参考了部分 UI 交互思路。
- **Traveler's Backpack（旅行者背包）**（Tiviacz1337，LGPL，https://github.com/Tiviacz1337/Travelers-Backpack）：参考了使用 NeoForge `AttachmentType` 持久化装备数据的常见用法。
- **Caelus API**（illusivesoulworks，LGPL-3.0+，https://github.com/illusivesoulworks/caelus）：解决了类似的鞘翅滑翔判定问题（实现方式完全独立）。
- **Tweakeroo / Tweakerge**（masa / TexTrue / CagayakeGirls，LGPL-3.0，https://github.com/sakura-ryoko/tweakeroo）：参考了「破坏无冷却」的功能思路。
- **time-in-a-bottle**（RealMangorage，https://github.com/RealMangorage/time-in-a-bottle）：参考了额外调用 `BlockEntityTicker` 加速熔炉的思路。
- **L2 家族（L2Library / L2MenuStacker / L2Hostility）**（lcy0x1，LGPL-2.1）：参考了随身工作台快捷打开与事件级缓存的机制思路。
- **Twilight Forest（暮色森林）**（TeamTwilight，LGPL-2.1，https://github.com/TeamTwilight/twilightforest）：参考了死亡时取消死亡与暂存物品的机制思路。
- **MaidUseHandCrank（女仆摇曲柄）**（sch246，MIT / CC BY-NC-SA 4.0，https://github.com/sch246/MaidUseHandCrank）：参考了将摇柄应力写入方块实体的架构思路。
- **Create: Rail Grinding**（Juni Knytt，MIT，https://github.com/JuniKnytt/CreateRailGrinding）：参考了速度平滑衰减的曲线思路。

## 四、贡献者素材（经作者授权）

以下素材由作者无偿提供，并授权用于本模组及其宣传素材（含发布视频）。署名按作者指定，不附带联系方式；授权记录由项目作者留存，未随包分发。

- **技能卡角色像素画**：署名 **玖诗雾（B站）**；授权用于模组本体及宣传视频；授权记录为 2026-12-12 聊天记录。
- **触手待机与攻击动画、kongfu_fight 动画**：署名 **史莱姆坍缩（B站）**；授权用于模组本体及宣传视频；授权记录为 2026-11-20、2026-12-12 聊天记录。

**Contributor Assets (Used with Permission).** The following assets were kindly provided by their authors, who permitted their use in this mod and its promotional materials (including release videos). Credit is given as requested by each author; no contact details are included. Permission records are retained by the project author and are not distributed with the mod.

- **Character pixel art for skill cards**: credit **玖诗雾 (Bilibili)**; permitted for the mod and promotional videos; chat record dated 2026-12-12.
- **Tentacle idle/attack and kongfu_fight animations**: credit **史莱姆坍缩 (Bilibili)**; permitted for the mod and promotional videos; chat records dated 2026-11-20 and 2026-12-12.