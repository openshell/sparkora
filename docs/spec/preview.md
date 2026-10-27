# 排版预览（wenyan 同核渲染）

> 回链：[系统说明总览](../README.md)

> 范围：本文只描述**公众号**（`gzh`）的 wenyan 排版预览。王朝小程序（`byd_miniapp`）不使用 wenyan，编辑步右侧的草稿消息流预览走 `BydDynastyPlainTextRenderer` 同源编译，见 [channel.md](channel.md) §2/§3.2。

职责：把当前版本正文渲染为公众号排版 HTML，并维护项目级预览样式（主题/高亮/Mac/脚注）。

> 2026-08-30 定稿，方案 A：预览与发布同核算子和图片通道，**preview HTML = 发布排版真值**。
> 深潜文档：[wenyan.md](../wenyan.md)（主题目录、`--custom-theme` 用法与限制、新增主题步骤）。

---

## 1. 融合架构（wenyan 双通道）

| 通道 | 实现 | 用途 |
|---|---|---|
| 预览 | 本机 `wenyan CLI`（`@wenyan-md/cli`，`WENYAN_CLI_PATH`）`render` 命令 | 纯排版输出 HTML，不碰微信 |
| 发布（S5） | 远程 `wenyan-server`（`WENYAN_MCP_SERVER_URL`，微信凭据配在 server 端） | `POST /upload`(+`x-api-key`)→fileId；`POST /publish`(fileId+.json)→`{media_id}` |

- 图片正文/封面**全部为图床公网 URL**（不再走 `asset://fileId` 通道，fileId 10 分钟 TTL 复杂度归零）。
- **S6 图库完全依赖图床，本地不留**：图片入库即直接转存图床（`ImageStorage.upload`），`storage_key` 非空；预览/发布组装时直接取 `storage_key` 拼公网 URL，**不再懒转存**。图床供应商抽象层 `ImageStorage`（当前实现七牛 `QiniuService`），切换供应商只需新增实现类 + 改配置（见 [img.md](../img.md)）。
- **配图组装规则（2026-09-01 定稿；2026-09-11 修订 R3，预览到发布衔接）**：`buildMarkdown` 后端发布链路统一组装为 frontmatter（`title` + 有封面时 `cover: <图URL>` + 手填 `author`/`source_url`）+ 正文；**预览页/复制排版只渲染纯正文**（`renderMarkdownHtml(contentMd)`），不再把 frontmatter 拼进前端 markdown（`@wenyan-md/core` 不解析/剥离 frontmatter，会导致 `<hr>`+`<h2>title:…</h2>` 残留）；frontmatter 组装职责完全移到后端发布链路。**插图落点完全由正文 markdown 引用决定**——正文中引用了哪张图（图床公网 URL）、出现在哪里，就是最终文章的落点；未被正文引用的选定插图**不自动追加文末**（所见即所得）。`cover` 仅进公众号草稿封面元信息，不在正文渲染——正文里看不到封面图属预期。
- **插图落点（2026-09-01 交互定稿）**：预览页工具栏「插图」面板按选定顺序列出已选插图，点击即以 markdown 图片语法插入编辑器光标处（左栏 md 可见可编辑，正文已引用的在面板内标绿 ✓）；正文里没引用的插图不会出现在文章中（不自动追加文末），口径在面板内明示。
- **配图建议的落点（2026-09-16，09-15 article-auto-illustrate）**：预览页配图抽屉「智能建议」tab 的候选，用户点「插入到此段」/「全部采用」时（用户批准后才执行）：① 经 `MarkdownEditor.insertMdAtAnchor(headingPath, md)` 把 `![](原图URL)` 插到**锚点标题行之后**（按标题首次出现定位；标题找不到退回光标处）；② 调 `POST /api/projects/{id}/images/{imageId}/body?action=add` 登记关联行（`sparkora_article_version_image`，P1-⑦ 后原 `body_image_ids` 逗号列已规范化）。**插图落点仍完全由正文 markdown 决定**；系统绝不自动写入。详见 [image.md](image.md)「配图建议」。
- **采纳即落库（10-11-img-suggest-adopt-persist）**：采纳结算（登记 + 插入含回滚）完成后，立即经 prop 注入的 persist 回调复用宿主 `StepPreview.saveContent` 落一次正文（不新增保存通道）：单张「插入到此段」成功 1 次；整组「全部采用」整组结算后**仅 1 次**（不逐张触发；组内单张失败不中断其余，persist 内容 = 最新 contentMd，与组内成败无关）。保存失败**不回滚**正文与登记行，失败走宿主 saveContent 既有中文警示（回调只吞错，无双 toast）；成功「正文已保存」toast 由宿主抑制（10-12-preview-leftover-cleanup R1：`:save-content` 注入 `silentSuccess` 静默变体，采纳链自有成功提示；工具栏保存/去发布前置存提示照旧）；「去发布」dirty 前置存语义不变（采纳已落库后 dirty=false，前置存为幂等空操作）。
- 删除图：`ImageService.delete` 落库删除 + 图床对象（非阻塞，失败仅 warn）。
- 降级链：wenyan CLI 不可达/超时/失败 → 简化保底渲染（`degraded=true` + 中文原因）；主题名按后端权威目录校验防 CLI 参数注入；CLI 超时 `WENYAN_RENDER_TIMEOUT_MS`（默认 30s）。
- **主题目录（09-11-wenyan-themes）**：权威清单由 `WenyanThemeCatalog` 固定，共 **15 个** = 8 个 wenyan 内置（`default/orangeheart/rainbow/lapis/pie/maize/purple/phycat`）+ 7 个 mdnice 社区主题（`custom:chazi 姹紫 / custom:mohei 墨黑 / custom:nenqin 嫩青 / custom:hongfei 红绯 / custom:lanqing 兰青 / custom:shanchui 山吹 / custom:quanzhanlan 全栈蓝`）。`.env WENYAN_THEME_NAMES` 已废弃，不再参与校验/下发。详见 [wenyan.md](../wenyan.md)。

---

## 2. 数据模型增量（幂等 ALTER）

| 表.列 | 类型 | 说明 |
|---|---|---|
| `sparkora_image_asset.storage_key` | VARCHAR(300) | 图床 key（**入库即转存，非空**；原 `qiniu_key` 语义通用化） |
| `sparkora_article_project.publish_media_id` | VARCHAR(128) | S5 公众号草稿箱 media_id（见 [publish.md](publish.md)） |
| `sparkora_article_project.publish_theme` | VARCHAR(64) | 发布所用主题 |
| `sparkora_article_project.published_at` | TIMESTAMP | 发布时间 |
| `sparkora_article_project.last_publish_error` | VARCHAR(1000) | 最近一次发布失败原因 |
| `sparkora_article_project.author` | VARCHAR(100) | S5+ 发布 frontmatter `author`（手填，可空） |
| `sparkora_article_project.source_url` | VARCHAR(500) | S5+ 发布 frontmatter `source_url`（手填，可空） |
| `sparkora_article_project.preview_theme` | VARCHAR(64) | S5+ 预览页当前主题（跨会话保持） |
| `sparkora_article_project.preview_highlight` | VARCHAR(64) | S5+ 预览页当前高亮主题 |
| `sparkora_article_project.preview_mac_style` | BOOLEAN | S5+ 预览页 Mac 代码块开关 |
| `sparkora_article_project.preview_footnote` | BOOLEAN | S5+ 预览页链接转脚注开关 |

---

## 3. 接口契约

| 方法 | 路径 | 权限 | 请求 | 响应 |
|---|---|---|---|---|
| GET | `/api/images/preview-options` | 三角色 | — | `{themes[], highlights[], defaultTheme, highlight, macStyle, footnote}`；`themes` 为**对象数组**（09-11-wenyan-themes）：`[{id, name, group, color, bright}]`，`group` 为 `builtin`/`community`，前端下拉按组呈现（内置主题 / 社区主题） |
| POST | `/api/projects/{id}/preview` | 三角色 | `?theme=&highlight=&macStyle=&footnote=`（query） | `{html, theme, highlight, macStyle, footnote, degraded, degradedReason?}`；业务失败 HTTP 200 + `R.fail`，未知主题 `R.fail(400)`（按权威目录校验防 CLI 参数注入）；前置未就绪 `R.fail(400)` |
| PUT | `/api/projects/{id}/preview-style` | ADMIN/EDITOR | `{theme?, highlight?, macStyle?, footnote?}`（只更新非 null 字段） | `R<Void>`；项目不存在 `R.fail(404)`；主题/高亮非目录内 `R.fail(400)`（校验复用 `PreviewService`/`WenyanThemeCatalog`） |
| PUT | `/api/projects/{id}/publish-meta` | ADMIN/EDITOR | `{author?, sourceUrl?}`（只更新请求中出现的字段，空串清空） | `R<Void>`；项目不存在 `R.fail(404)`；`author>100`/`sourceUrl>500` `R.fail(400)` |

- **依赖顺序**：项目状态 VERSIONS_READY 才可预览（`POST /preview` 校验，否则 `R.fail(400)`）；
- 七牛配置开关 `QINIU_ENABLED`（AK/SK 兼容旧裸名 `${AK}` `${SK}` 回退）：关闭时 `preview` 直接 `R.fail("图床未配置…")`；已配置但上传失败 `R.fail(500,"图床上传失败: …")`。
- 状态推进：预览不改变项目状态。
- 发布（S5）：与预览同参同源渲染，preview HTML = 发布真值；字段级契约见 [publish.md](publish.md)。
- `PUT /preview-style` 用 `UpdateWrapper` 显式 `set` 仅目标列（避免 `updateById` 全字段覆盖把并发写入回写旧值）。

---

## 4. 前端

- `StepPreview.vue`（`/projects/:id/preview` 子路由，步骤三）：`preview-options` 下拉/开关控件读后端配置；右侧为 `PreviewPane` 手机拟真窗（pane-head「公众号预览」+ 进度细条 + 渲染失败错误 tag/重试），渲染走本机 `@wenyan-md/core` 纯正文渲染，产物经 `sanitizeWenyanHtml` 清洗后 **`v-html` 注入**（**已无 iframe `srcdoc`/degraded 黄条**：浏览器端渲染无降级链，失败走 pane 内错误提示与重试）；主题/高亮/Mac 变更只替换 `.wenyan-preview` 容器级共享 `<style>`，不重渲染（**footnote 例外**：影响 DOM 结构走重渲染，`StepPreview.onWechatRebuild`）；预览容器只有**一次性淡入**（首帧渲染完成/主题切换应用完成时点亮 0.18s，内容更新不重放，10-12-preview-draft-copy-defense R4）。**「复制排版」三级降级链（10-12-preview-draft-copy-defense R1）**：① 安全源原生 `navigator.clipboard.write`（ClipboardItem 富文本）；② 隐藏 contenteditable + `execCommand('copy')` 富文本（Chrome 非安全源 http://IP:8088 下 ① 不可用 → 恒走本级）；③ Markdown 源文纯文本兜底（提示明确告知非排版）；逐级失败才降级且不静默、全部失败才报错。PC-only（双 pane 可拖拽分栏，拖拽条记忆 localStorage）。
- 四步流程 `maxReachableStepOf` 扩到 `index=3`（发布），发布步对 VERSIONS_READY/PUBLISHED_DRAFT 解锁。
- 配图并入预览：工具栏「配图」面板提供图库插入 + AI 生图（文生图/图生图，产物进图库后插入正文）两种来源；封面走 frontmatter `cover` 元信息（见 [image.md](image.md)）。**无任何自动写入路径**（09-27-image-insert-bugs：AI 生图完成不再自动插入正文，插入/设封面一律用户显式点）。
- **配图计数口径（09-27-image-insert-bugs）**：工具栏「配图 N · 待传 M」与发布页「插图 N 张」**同源**，都调 `frontend/src/utils/bodyImageRefs.js` 的 `countBodyImages`/`parseBodyImageRefs`——**唯一真值 = 当前正文 markdown 里的图片引用**（`![](target)`，按 target 去重）。`N` = 非 token 的图片目标数（**封面不计入**：封面走 `cover_image_id`，不经正文）；`M` = **仍可上传**的粘贴图占位数（`sparkora-img:` 且内存条目仍在、属当前项目）；已失效占位既不计入 `N` 也不计入 `M`，由顶部警示条单独呈现。此前口径（分母=图库快照 images 含封面、分子=快照∩正文、发布页数关联表）三处互不一致，已废弃。
- **草稿兜底（10-12-preview-draft-copy-defense）**：dirty 翻转仍立即写本地草稿（`sparkora-preview-draft-<id>`），且 dirty 期间对 `contentMd` ≈1s 节流跟随写入（leading+trailing）——崩溃/误关后恢复贴近最近一次编辑，保存成功且保存期间无新编辑才清 draftKey（10-12-preview-leftover-cleanup R4 保存竞态防御：保存 await 期间有新编辑时落库的是请求时快照，dirty 保持、草稿保留最新编辑）；恢复草稿进页顶部**常驻 `el-alert` 警示条** + 「放弃草稿（回退已保存版本）」动作；普通编辑产生的 dirty 不出现该警示条。不做自动保存（维持手动保存 + 草稿兜底模型）。
- 预览到发布衔接（09-11-preview-publish-bridge）：预览页/复制排版只渲染**纯正文**（无 frontmatter 残留）；「去发布」时若正文 dirty 自动先保存再跳转（失败停留并提示）；预览主题/高亮/Mac/脚注变更防抖落库项目级（`PUT /preview-style`），刷新/跨会话保持；工具栏宽度档位 `phone/tablet/full` 仅作用于预览容器视觉（10-12-preview-draft-copy-defense R6 起记 localStorage `sparkora.previewWidth`，刷新保持）；`ctrl-bar` 粘性 + 间距打磨。
- **主题选择范围（09-11-wenyan-themes）**：预览页主题下拉按「内置主题 / 社区主题」两组列出全部 15 个主题，社区主题显示中文名与色点；社区主题 `custom:*` 通过本机 CLI `--custom-theme <本地CSS绝对路径>` 渲染（CSS 随后端包内置），与内置主题一样可选、可预览、可发布。
- **主题渲染分支（09-11-wenyan-themes）**：内置主题传 `--theme <id>`；社区主题传 `--custom-theme <abs css>` 且**不传 `--theme`**（同传时 `--theme` 覆盖 `--custom-theme`）；`--custom-theme` 不支持网络 URL。CSS 由 `WenyanThemeCatalog` 启动时从 classpath 物化到数据盘 `{IMAGE_STORAGE_DIR}/../tmp/wenyan-themes/`（jar 安全），物化失败该主题走降级链。

---

## 4.1 剪贴板传图暂存（09-27-preview-clipboard-image）

预览页粘贴剪贴板图片**不再即时上传七牛**：先在前端会话暂存区登记（`frontend/src/utils/pendingImageStore.js`，模块级单例、**不持久化**），正文插入占位 token `![](sparkora-img:<id>)`；右侧预览把 HTML 中该 token 的 `src` 投影为本地 `blob:` URL **即时可见**（不落库）。

- **上传唯一触发点 = 预览页「去发布 →」**（`composables/usePendingImageFlush.js`）：对正文**仍被引用**的暂存图逐张 `POST /api/images/upload`（复用既有上传接口，无新后端接口）→ 正文 token 精确替换为图床公网 URL → **保存最终正文（落库成功）→ 才清内存条目** → 跳发布页。未被正文引用的暂存条目直接移除并 revoke（**不上传**）；任一张失败即中止跳转、保留条目可重试。
- **先落库、后清条目（09-27-image-insert-bugs R1.4，硬顺序）**：条目清理（含 `revokeObjectURL`）必须发生在 `saveContent()` **成功之后**。反过来做会在「图床已收到对象」与「正文落库 URL」之间留一个窗口，窗口内任何整页重载都得到最坏组合（图有、正文仍是 token、内存条目已删）→ 重载后 token 永久失效且无提示。保存失败时返回 `entriesKept`，**保留全部条目 + 中止跳转 + 可直接再点「去发布」重试**（重试时 `goPublish` 开头的 `isDirty → saveContent` 会把 URL 版正文补存，随后 `extractTokens` 为空直接放行，不会「不保存正文就跳转」）。上传成功后 best-effort 补登记 `sparkora_article_version_image`（失败仅 warn，不阻断发布）。
- **失效占位必须可见（09-27-image-insert-bugs R1.1/R1.2）**：内存里查不到条目的 token（整页重载/跨项目遗留），在预览里**不再退化成破图**，而是替换为可见占位块 `<span class="sparkora-img-missing">粘贴图片已失效，请重新粘贴</span>`（虚线框 + 危险色 + ≥44px，`PreviewPane` 以 `:deep()` 定义样式，`v-html` 注入不受 scoped 属性限制）。实现走 DOM 级投影 `pendingImageStore.projectBodyTokens(html, resolver)`（**必须早于 `sanitizeWenyanHtml`**，后者只摘危险节点/属性，占位 span 可安全通过）。同时正文含失效占位时，页面顶部展示 `el-alert` 警示条（数量 + 处置建议）。
- **前置校验**：粘贴时按 png/jpg/webp + ≤`IMAGE_MAX_UPLOAD_MB`（默认 10MB）过滤；无扩展名的剪贴板 File 按 MIME 补名（后端按文件名扩展名校验），沿用 `AiImageDrawer` 既有口径。
- **复制排版拦截**：正文含 token 时点「复制排版」被拦截，**文案区分「待上传」与「已失效」**（已失效的提示重新粘贴/删占位——点「去发布」也传不上去，统一提示「先去发布」会把用户引到无效操作），不组装带失效引用的 HTML。
- **跨项目隔离**：暂存按项目分组，项目切换时 `clearProject(旧 id)` 释放条目与 blob URL；进入预览页时另调 `clearOthers(当前 id)` 兜底——项目列表跳转走「卸载重挂载」，`watch(projectId)` 首帧拿不到旧 id，否则旧项目 blob URL 会话级泄漏。
- **渲染时机（风险 R-a 实测）**：`@wenyan-md/core`(marked 15) 对 `![](sparkora-img:<id>)` 原样输出 `<img src="sparkora-img:<id>">`（未做协议过滤），故替换在**渲染后 HTML 侧**按 `src` 属性进行（`projectBodyTokens`），markdown 输入侧与落库正文保持不变。
- **发布防呆**：发布页与后端 `PublishService` 均拒绝含 `sparkora-img:` 的正文（详见 [publish.md](publish.md)）。

---

## 5. 已知限制与风险（登记）

- `pic.caiqz.cn` 仅有 http（https 证书未配）：预览从 localhost 拉不成问题；公众号内显示的是微信端上传后的 URL，不受影响。后续可加 https。
- wenyan-server 2.0.11 鉴权中间件对错误 key 挂起（不返回 401）：客户端超时不宜过长，且建议 server 升级。
- theme 清单由后端 `WenyanThemeCatalog` 权威固定（15 个），不依赖 server 端注册：主题只在本机 CLI 渲染阶段应用，wenyan-server 只收渲染后的 HTML，不感知主题。`.env WENYAN_THEME_NAMES` 已废弃。
- **社区主题 CSS 禁止外链图片（09-11-quanzhanlan-broken-image）**：发布时 wenyan-server 会下载渲染 HTML 中引用的所有图片，任一外链失效即整次发布失败（报错「下载图片失败 URL」）。新增/维护社区主题必须自检 `grep -nE "url\(https?://" src/main/resources/wenyan-themes/*.css frontend/src/assets/wenyan-themes/*.css` 为空；历史事故：全栈蓝 `quanzhanlan.css` 曾引用失效图壳图标（`imgkr.cn-bj.ufileos.com`，HTTP 400）致发布失败，已移除。详见 [wenyan.md](../wenyan.md)。
- **剪贴板暂存图不持久化（09-27-preview-clipboard-image；09-27-image-insert-bugs 修订）**：刷新/关页/换设备/浏览器标签丢弃后未上传的暂存图**必然丢失**（策略不变，用户明确保持「刷新丢临时图」），正文残留 `sparkora-img:<id>` token。**修订后不再静默**：预览渲染为可见失效占位块 + 顶部警示条，且「复制排版」「去发布」「发布页确认发布」三处均阻断并给出可执行提示（需重新粘贴或删除占位；后端 `PublishService` 同口径防呆为兜底）。上传后**先落库 URL 版正文再清条目**，因此「图已在图床、正文仍是 token」的丢失窗口已消除。**尚未覆盖**：无 `beforeunload` 离开确认（PRD R1.5 的兜底项未实现，design §6/§7 已按「可见 + 阻断」收敛），暂存丢失仍只发生在用户主动或浏览器强制重载时。

---

## 6. 关键实现路径

- 后端：`com.sparkora.service.PreviewService`（渲染/降级/主题校验）、`com.sparkora.service.WenyanThemeCatalog`（15 主题权威目录 + CSS 物化）、`com.sparkora.wenyan.*`（CLI 调用）、`config.WenyanProperties`；控制器端点：`ProjectPreviewController#preview` / `#savePreviewStyle` / `#savePublishMeta` / `#publishOptions`、`ImageController#previewOptions`（09-27-split-monoliths 起预览相关端点自 `ArticleProjectController` 拆出，路径/鉴权不变）。
- 前端：`views/project/StepPreview.vue`、`components/MarkdownEditor.vue`（`insertMd` / `insertMdAtAnchor`）、`utils/pendingImageStore.js`（剪贴板暂存区 + 占位 token 工具 + `projectBodyTokens` 预览投影）、`composables/usePendingImageFlush.js`（发布前转存编排，先落库后清条目）、`utils/bodyImageRefs.js`（**正文图片引用解析 = 插图计数唯一口径**，09-27）、`components/preview/PreviewPane.vue`（失效占位块样式 + 一次性淡入，10-12）、`utils/textStat.js`（正文字数统计：剥图片语法/链接目标/结构标记后非空白字符计数，10-12 R5）、`utils/wenyanThemes.js`（浏览器预览 CSS 兜底）。
- 表：`sparkora_article_project`（preview_* / author / source_url）、`sparkora_image_asset.storage_key`。
