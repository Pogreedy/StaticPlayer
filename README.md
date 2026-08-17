# Static Player

Minecraft 1.12.2 Forge 独立服务端假人模组，不依赖 Carpet；客户端无需安装。

## 命令

```text
/player spawn <name> [x y z [yaw pitch]]
/player remove <name>
/player list
/player attack <name> <entityId>
/player break <name> <x> <y> <z>
/player place <name> <x> <y> <z> [face [hitX hitY hitZ]] [main|off]
/player use <name> <x> <y> <z> [face [hitX hitY hitZ]] [main|off]
/player use <name> air [durationTicks] [main|off]
/player slot <name> <1-9>
/player offhand <name>
/player sneak <name> <true|false>
/player gamemode <name> <survival|creative|adventure>
/player pickup <name> <on|off|status>
/player chunkload <on [radius]|off|status>
/player drop <name> [amount|one|stack|all]
/player give <name> <item> [amount] [metadata]
/player inventory <name>
/player tp <name> <x> <y> <z> [yaw pitch]
/player look <name> <yaw> <pitch>
/player look <name> <x> <y> <z>
/player skin <name> [sourcePlayer|refresh|reset]
/player mine <name> <x1> <y1> <z1> <x2> <y2> <z2>
/player build <name> <x1> <y1> <z1> <x2> <y2> <z2>
/player task <name> <status|pause|resume|stop>
```

命令权限等级为 2。`face` 可取 `up/down/north/south/west/east`；`hitX hitY hitZ` 是方块内部的精确命中坐标，范围均为 0～1，默认 `0.5 0.5 0.5`。

### 放置语义

`place` 的 `x y z` 是新方块最终占用的位置，而不是被点击的支撑方块。默认 `face=up`，即点击目标位置下方方块的顶面。例如：

```text
/player place Alex 10 65 10
/player place Alex 10 65 10 north 0.25 0.75 0.5
```

只有主手为 `ItemBlock` 才允许执行；目标格和支撑格都必须位于已加载区块。命令使用原版 `PlayerInteractionManager.processRightClickBlock`，所以会经过 Forge 交互事件、放置权限和物品消耗逻辑。

### 交互和物品

- `use ... x y z`：右键方块。手持 `ItemBlock` 时临时以空手交互，可操作门、拉杆、箱子但不会与 `place` 重叠；手持桶、锄、骨粉等非方块物品时保留其正常的对方块用途。假人没有网络连接，因此箱子可以安全触发交互，但不会真的打开一个 GUI 窗口。
- `use ... air`：使用非方块主手物品。食物和饮料会立即完成；弓默认满蓄力，可用 `durationTicks` 指定蓄力时间，例如 `air 10`。主手为方块时会提示改用 `place`。
- `slot`：切换主手快捷栏槽位，用户参数为 1～9。
- `offhand`：交换当前选中快捷栏物品与副手物品。`place` 和 `use` 末尾可指定 `main` 或 `off`；自动建造在主手没有方块时也会尝试副手。
- `sneak`：设置持久的潜行显示和交互状态。自动建造临时潜行后会恢复该设置。
- `gamemode`：切换生存、创造或冒险模式。创造模式通过原版 `PlayerInteractionManager` 生效，可无限放置；假人没有客户端连接，因此仅保留服务端能力和交互规则。
- `pickup`：开启后，每 5 tick 检查一次假人周围 2 格范围，每轮最多处理 16 个掉落物，并走原版拾取事件、所有者限制和背包容量逻辑。查询覆盖的任一区块未加载时整轮跳过。
- `chunkload`：控制全局 Forge Chunk Ticket 开关。`on` 会让所有现有及以后生成的假人加载周围区块；可选半径为 0～3，省略时使用配置值。`off` 立即释放全部票据，`status` 显示假人、票据和区块总数。
- `drop 5`：从主手准确丢出最多 5 个；`one` 丢一个，`stack` 丢当前整组，`all` 清空并丢出整个背包。
- `give Alex minecraft:stone 64`：直接向假人背包加入物品；可选 metadata，背包容量不足时会报告实际加入和拒绝的数量。
- `inventory Alex`：打开假人背包并自由取放物品。使用原版五行箱子界面，无需客户端安装模组；前 41 格依次映射假人的 36 格主背包、4 格盔甲和1格副手，最后4格是不可操作的界面占位格。仅拥有 `/player` 权限等级 2 的真实玩家可以打开。
- `tp`：只移动已有假人，并立即向追踪客户端发送传送包。
- `look`：可直接设置 yaw/pitch，或让假人看向世界坐标；身体、头部和俯仰会立即同步给附近客户端。
- `list`：显示名称、维度、精确坐标以及当前主手物品和数量。
- `skin Alex`：按假人名称自动加载正版皮肤；`skin Alex Notch` 指定另一个正版玩家的皮肤；`refresh` 忽略有效期并刷新；`reset` 清除纹理并恢复 UUID 对应的默认 Steve/Alex。

### 皮肤加载

- 优先复用当前在线玩家 `GameProfile` 中已有的 `textures` 属性，其次使用内存/磁盘缓存，最后异步查询 Mojang Profile API 和 Session Server。
- 网络和磁盘读取由两个守护工作线程完成，连接与读取超时均为 5 秒；GameProfile 修改和网络包发送始终切回服务器主线程，不阻塞 TPS。
- 缓存保存在 `config/staticplayer/skins/<玩家名>.json`，保存 Mojang 返回的原始 `value`、`signature` 和缓存时间；有效期 7 天。网络故障时允许回退到过期但签名仍有效的缓存。
- 相同玩家名的并发请求会合并，避免批量生成假人时重复访问 Mojang。
- 换肤时按“销毁实体 → REMOVE_PLAYER → ADD_PLAYER（含新签名纹理）→ 重新追踪生成”刷新附近客户端。普通生成也会在实体生成包之前发送 `ADD_PLAYER`；移除时发送 `REMOVE_PLAYER`，不会留下客户端档案引用。
- 玩家存档 `.dat` 和原版 `usercache.json` 不包含皮肤纹理本体。曾上线玩家若已有本模组缓存会直接复用，否则仍需查询 Mojang；当前在线玩家则可直接复制其签名纹理。
- 不支持任意图片 URL。自定义 URL 生成的 `textures` 没有 Mojang 签名，在启用安全纹理检查的 1.12.2 客户端上并不可靠。

### 自动化任务

- `mine` 按由低到高的顺序处理两个坐标围成的长方体，跳过空气和不可破坏方块，并使用假人当前工具调用原版 `tryHarvestBlock`。掉落物仍是普通世界实体，假人不会为拾取物品而移动或运行碰撞逻辑。
- `build` 按由低到高的顺序，用当前主手 `ItemBlock` 填充长方体。每个位置会寻找已加载、不可替换的相邻支撑方块，并以潜行右键方式放置，避免意外打开容器。
- 每个假人同时最多一个任务；服务器最多同时保留 32 个活动任务。单个任务最多 4096 个位置，所有目标必须在假人 64 格范围内。
- 启动时，任务覆盖的全部区块必须已经加载。执行每次动作前会再次通过 `getLoadedChunk` 检查；区块中途卸载时进入 `WAITING_CHUNK`，区块重新加载后自动继续，绝不创建区块票或强制加载。
- 调度器每 5 tick 执行一次。每个任务每轮最多检查 32 个候选位置，且最多执行一次真实挖掘或放置动作；它不向假人添加 AI、移动或每实体 tick 更新。
- `task ... pause/resume/stop` 可随时暂停、恢复或终止，`status` 显示进度、实际动作数、跳过数和等待/阻塞原因。假人被移除或离开原维度时任务立即失效。
- 主手方块耗尽、没有支撑面或放置被保护插件/事件拒绝时，建造任务进入 `BLOCKED`，补充资源或处理原因后使用 `resume` 重试当前位置。
- 自动化任务不持久化，服务器停止时全部清除。大范围方块更新和掉落物仍可能影响 TPS；启动命令会明确显示性能提醒。

## 注意事项

- 当前版本默认隐藏假人的 Tab 条目。首次生成和每次开始追踪时，会针对真实观察者发送 `ADD_PLAYER → SPAWN_PLAYER → 实体资料/装备 → REMOVE_PLAYER`，客户端取得 `GameProfile` 和皮肤后立即清理玩家列表条目。
- Forge 的 `StartTracking` 事件发生在 Tracker 第一个生成包之后，因此模组会在事件中补发一次带临时玩家档案的生成包。这样玩家离开视距、切换维度或稍后登录后重新追踪假人时，假人和皮肤仍能正确显示，而不会为了可靠性长期占用 Tab。
- 自动拾取是唯一新增的持续开关，仍复用 5-tick 调度器，不修改假人的空 `onUpdate/onEntityUpdate`。执行 `/player pickup <name> off`、移除假人或停止服务器都会立即清除该行为。
- 全局区块加载默认关闭，配置位于 `config/staticplayer.cfg` 的 `chunk_loading` 分类；`enabled=false`，默认 `radius=3`（7×7、每个假人49区块）。命令修改会立即写回配置，重启后继续采用该全局设置。
- 区块加载没有 tick 扫描。开启/关闭、生成、传送、移除和停服时才管理票据；假人通过 `tp` 移动到另一个已加载位置后，旧票据会释放并在新范围重新申请。移除假人、卸载维度或停止服务器都会释放票据。
- Forge 常见的单票据区块深度可能小于49；模组会把一个假人的7×7范围自动拆分到多个票据。总票据数仍受 `forgeChunkLoading.cfg` 限制；申请不足时会回滚该假人的全部新票据并明确报告，不会静默只加载部分范围。
- 强制加载意味着范围内的实体、方块实体、红石和其他世界逻辑会在没有真人时继续运行，可能显著影响 TPS。命令执行时会在聊天和控制台警告；普通挂机建议使用 `radius=0`，确实需要跨区块结构时再提高范围。
- 当前假人和自动化任务不跨重启恢复；启动时若 Forge 提供上次异常关闭遗留的票据，本模组会主动释放，避免出现没有假人所有者的幽灵常加载区块。
- 数据持久化和附身模式没有实现。前者需要不强制加载区块的延迟恢复状态机以及模组物品 NBT 迁移；后者需要持续转发输入、移动和视角网络状态，两者都不适合在未破坏零 Tick 底线前贸然加入。

## 性能和安全

- 假人的 `onUpdate()` 和 `onEntityUpdate()` 为空，无 AI、饥饿、药水、物品或移动更新。
- 禁用重力、移动、推动、实体碰撞和碰撞箱；不注册 tick 事件，不扫描世界。
- 所有坐标和实体动作直接查询 `ChunkProviderServer.getLoadedChunk(chunkX, chunkZ)`；返回 `null` 就拒绝操作，绝不隐式加载区块。这样也不依赖 Forge 对 `isBlockLoaded` 的额外重载。
- 生成通过 `WorldServer.spawnEntity` 交给原版 `EntityTracker` 注册，避免重复追踪。
- 移除通过 `removeEntityDangerously` 触发 Tracker 解绑和销毁包。
- 世界卸载和服务器停止时清空全部引用，假人不持久化到磁盘。

## 关于持久化

当前版本有意不自动恢复。可靠恢复不只是保存名字和坐标，还必须处理维度加载顺序、名称冲突、完整背包 NBT、模组物品缺失以及目标区块不得被恢复流程强制加载。贸然在启动阶段生成会破坏本模组的“绝不隐式加载区块”约束。

后续若加入持久化，建议使用每个存档目录下的 `staticplayer.json`：保存 UUID、名称、维度、位置、朝向和压缩后的背包 NBT；在对应维度加载完成后，仅当目标区块已由其他原因加载时恢复，否则保持待恢复状态。该检查可以挂在低频世界事件而不是每 tick 扫描。

## 构建

```text
gradlew.bat build
```

成品：`build/libs/staticplayer-1.0.0.jar`
