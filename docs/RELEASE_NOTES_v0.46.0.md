# 易宸商城 YiChen Mall v0.46.0 · 商品相册与图文详情

## 一句话

商品从「一张主图」变成「相册多图轮播 + 竖排图文详情」：新建 `pms_spu_image`，管理端抽屉里可加图、排序、删图，买家详情页首屏能左右滑动看相册、下滑看详情长图——**老商品什么都不传，仍回退主图，行为与 v0.45.0 完全一致**。

## 做了什么

1. **新建 `pms_spu_image`（V33）** —— `spu_id / url / type（1 相册 2 详情图）/ sort_no / tenant_id / created_at / deleted`，索引 `idx_spu_type_sort (spu_id, type, sort_no)`。
2. **`SpuImageService` 是唯一实现** —— `imagesOf(spuId)` 一次查两类返回 `SpuImages(images, detailImages)`、`urlsOf(spuId, type)`、`replace(spuId, type, urls)`（先校验、再逻辑删旧行、按数组下标写 `sort_no` 插新行）、`validate(type, urls)` 公开给前端同口径调用。
3. **契约：整组覆盖** —— `POST/PUT /api/admin/spus` 加可选 `images` / `detailImages`；**`null` 不动、`[]` 清空、传数组整组替换**。管理端表单是完整状态，所以它总是传数组（删到空也能存）。
4. **两个详情接口下发、列表不下发** —— `GET /api/admin/spus/{id}` 与 `GET /api/mall/spus/{id}` 返回 `images` / `detailImages`（按 `sort_no` 升序）；列表接口刻意不带，避免每页 20 个商品多一次 `IN` 查询。
5. **管理端编辑抽屉** —— 主图下方新增「商品相册」「图文详情」两段网格：96px / 72px 缩略图、首图带「封面」徽标、`←` `→` 移动、`×` 删除、满额隐藏上传位，文案「已上传 3/9 张，← → 调整顺序」。
6. **买家 H5 详情页** —— 顶部静态单图改 `van-swipe` 轮播（隐藏默认指示条，右下角自定义「1/3」角标，点击开 `showImagePreview` 大图）；「商品详情」区由单图改为遍历 `detailGallery` 的竖排长图。**坏图按 URL 记忆**：轮播里挂一张只切那一张的首字占位，不整块塌掉。

## 两个设计取舍

**为什么单独建表，不在 `pms_spu` 上加 JSON 列**：图片要单独排序、单独增删，以后还要按张审核/替换/统计；JSON 列做不到「按 `sort_no` 取第 1 张当封面」这类查询，也让 `tenant_id` 与逻辑删除失去意义。

**为什么不建「带 `deleted` 的唯一键」**：`(spu_id, type, sort_no)` 若做唯一键，删掉两张再插新图就会撞键——M30 满减、M31 限时折扣都踩过这个坑。`sort_no` 的连续性由 `replace` 按数组下标保证，唯一性不需要数据库兜。

## 边界（服务端校验，中文业务错误）

| 项 | 规则 | 报错 |
|---|---|---|
| 相册张数 | ≤ 9 | `商品相册最多 9 张` |
| 详情图张数 | ≤ 20 | `详情图最多 20 张` |
| 地址协议 | 必须以 `http://` / `https://` / `/` 开头 | `图片地址需以 http://、https:// 或 / 开头` |
| 单条长度 | ≤ 512 字符 | `图片地址过长（最多 512 字符）` |
| 组内重复 | 同组内不得重复 | `相册内有重复图片：xxx` |

前两条在 DTO 用 `@Size` 拦（`code 400`），后三条在 `SpuImageService.validate` 拦（`code 1000` 业务错误）。**校验失败的编辑整单不落库**，旧图保持原样。

## 演示数据

`scripts/demo_data.sql` 给「星辰 X5 Pro」配齐 3 张相册（正面 / 银色 / 背面）+ 2 张详情长图（影像 / 闪充），配套 4 个新 SVG 放 `yichen-mall-app-ui/public/goods/`。

注意：这些是 H5 容器内的相对路径（`/goods/*.svg`），**管理端站点没有该资源**，所以管理端抽屉里显示「取不到图」占位——这是既有现状（v0.45.0 给订单列表加 `badThumbs` 兜底就是为这个），商品主图同样如此，不是本次引入的问题。

## 测试

- 后端 1108 → **1126** 单测（`SpuImageServiceTest` 14 例 + `SpuServiceTest` 38→42 例）；`mvn -B clean verify` BUILD SUCCESS，JaCoCo 逐模块门槛全部达标。
- 管理端 307 → **317**（`spuImages.spec.ts` 10 例），`npx vitest run` + `vue-tsc --noEmit` + `npm run build` 全绿。
- H5 282 → **291**（`goodsGallery.spec.ts` 9 例），同样三件套全绿。
- `scripts/mall_e2e.py` 75 → **89 项**（建→查→改→五类校验→逻辑删核对→清理无残留）。
- `scripts/ci-e2e.sh` 二十九套全绿，累计 **1823 项断言**（上一版 README 记 1791，本轮按实测逐套汇总，差额为此前未计入的 18 项）。

## 升级提示

- **有数据库变更**：Flyway `V33__spu_images.sql` 自动建表，无需手工执行。
- **配置项零变化**：没有新增开关，图片上传继续复用 `POST /api/admin/files/upload`（`subDir` 白名单 `goods`）。
- **向后兼容**：老商品没有相册行，`images` / `detailImages` 返回空数组，H5 自动回退 `mainImage` 单图——与 v0.45.0 的展示完全一致。
- 图片上传上限仍由 `yichen.mall.storage.max-size-mb` 控制，单条 URL 上限 512 字符。

## 文档

- 设计：`docs/设计_M49-商品相册与图文详情.md`
- 约定：`AGENTS.md` 新增「商品相册与图文详情（M49）」一条
