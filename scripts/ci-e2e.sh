#!/usr/bin/env bash
# 易宸商城 · 端到端回归一键入口（CI 与本地共用）
#
# 只启动 e2e 需要的最小服务集：mysql / redis / s3 / app
# （不构建 web / app-ui，镜像与启动开销减半；H5 与管理后台的静态资源不由接口回归覆盖）
#
# 流程：
#   1. docker compose up -d --build mysql redis s3 app
#   2. 轮询 /api/ping 等待后端就绪（表结构由后端启动时的 Flyway 迁移建好）
#   3. 导入演示数据（空库首启时必需）
#   4. 依次运行 mall / member / comment / comment-ops / payment / refund / refund-v2 / refund-reason /
#      refund-batch / ship-batch / coupon / order-center / favorite / logistics / return-trace / freight /
#      promotion / flash-sale /
#      product-bulk / points / comment-reward / sign-in / point-exchange / recon / dashboard / tenant /
#      shop-entry / shop-dashboard / tenant-isolation / replenish / replenish-receipt / supplier /
#      replenish-inspect / purchase-return / supplier-reconcile / purchase-amount /
#      stocktake / stocktake-trend / stocktake-reason / stocktake-gap / inventory-turnover /
#      member-rfm / discount-review / cash-journal / cash-transfer / account-close /
#      bank-statement / purchase-invoice / order-invoice / pay-requires-invoice / order-invoice-red /
#      purchase-invoice-red / gr-ir-trace / prepayment / after-sale-timeout /
#      tenant-expire / job-run / oper-log / rbac / idempotency / consistency / notice 六十七套回归
#      （任一失败即整体失败）
#   5. 失败时 dump 全部容器日志；无论成败都复位演示数据并 down -v 清理
#
# 退出码：与首个失败的回归脚本一致；全部通过为 0。
# 可用环境变量：
#   YICHEN_ADMIN_PASSWORD   初始管理员密码（默认 yichen123）
#   YICHEN_API              后端地址（默认 http://localhost:8081）
#   YICHEN_MYSQL_CONTAINER  MySQL 容器名（默认 yichen-mall-mysql-1，支付并发脚本查库用）
set -Eeuo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 1

export YICHEN_ADMIN_PASSWORD="${YICHEN_ADMIN_PASSWORD:-yichen123}"
export YICHEN_API="${YICHEN_API:-http://localhost:8081}"
export YICHEN_MYSQL_CONTAINER="${YICHEN_MYSQL_CONTAINER:-yichen-mall-mysql-1}"

# 当前这一套脚本的输出同时 tee 到这里：失败时 finish 能回溯最后一套的断言，
# 不用再去翻容器日志（容器日志只说明「后端怎么了」，说明不了「哪条断言红了」）。
E2E_LOG="$(mktemp -t yichen-e2e.XXXXXX)"
LAST_SUITE=""

finish() {
  local rc=$?
  trap - EXIT
  if [ "$rc" -ne 0 ]; then
    # 先给「是哪套、哪条断言」：脚本自己的输出比容器日志有用得多
    printf '\n[e2e] 回归失败（exit %s），最后一套：%s\n' "$rc" "${LAST_SUITE:-（未进入任何套）}"
    if [ -s "$E2E_LOG" ]; then
      local fails
      fails="$(grep -E '^\[FAIL\]' "$E2E_LOG" || true)"
      if [ -n "$fails" ]; then
        printf '\n[e2e] 失败断言：\n%s\n' "$fails"
        # 在 GitHub Actions 里打成 annotation，失败摘要直接指向断言
        while IFS= read -r line; do
          printf '::error::%s\n' "${line//%/%25}"
        done <<< "$fails"
      fi
      printf '\n[e2e] 最后一套脚本输出尾部（25 行）：\n'
      tail -25 "$E2E_LOG" || true
    fi
    printf '\n[e2e] 输出容器日志 …\n'
    docker compose logs --tail=200 2>/dev/null || true
  fi
  # 复位演示数据，避免测试商品/订单污染下一次运行（容器仍在时执行）
  if docker compose ps --status running --services 2>/dev/null | grep -qx mysql; then
    printf '\n[e2e] 复位演示数据 …\n'
    bash scripts/dev.sh demo || true
  fi
  printf '\n[e2e] 清理容器与数据卷 …\n'
  docker compose down -v --remove-orphans 2>/dev/null || true
  rm -f "$E2E_LOG"
  exit "$rc"
}
trap finish EXIT

# 空卷起步：`pms_stock_log` / 补货单 / 退货单这类旁路留痕不会被 demo 复位清掉（demo 只重插商品），
# 本地跑过截图造数或手工联调后直接 up 会把历史单带进来，让「只写了一条流水」这类断言误红
# （v0.57.0 收口时踩到：第 32 套 3 项断言因库里另有 2 条采购入库流水失败）。末尾本来就 down -v，
# 开头再清一次只是把「干净起点」写实。
printf '\n[e2e] 清空数据卷，保证干净起点 …\n'
docker compose down -v --remove-orphans 2>/dev/null || true

printf '\n[e2e] 启动最小服务集（mysql / redis / s3 / app）…\n'
docker compose up -d --build mysql redis s3 app

printf '\n[e2e] 等待后端 %s/api/ping 就绪（最多 240s）…\n' "$YICHEN_API"
ready=0
for i in $(seq 1 240); do
  if curl -fsS -m 2 -o /dev/null "$YICHEN_API/api/ping" 2>/dev/null; then
    ready=1
    break
  fi
  sleep 1
done
if [ "$ready" -ne 1 ]; then
  printf '[e2e] 后端 240s 内未就绪\n' >&2
  exit 1
fi
printf '[e2e] 后端已就绪（schema 由 Flyway 迁移建好）\n'

printf '\n[e2e] 导入演示数据 …\n'
bash scripts/dev.sh demo

# 演示数据复位是按商品逐条提交的，紧跟其后的首个请求可能刚拿到「SPU 已落库、SKU 尚未落库」的瞬间，
# 让商城链路的「商品详情含 SKU」偶发失败。这里等首个商品详情真正带出 SKU 再开跑（最多 60s）。
printf '[e2e] 等待演示商品详情可读 …\n'
for i in $(seq 1 60); do
  spu_id=$(curl -fsS -m 2 "$YICHEN_API/api/mall/spus?pageSize=1" 2>/dev/null \
    | python3 -c 'import json,sys;d=json.load(sys.stdin).get("data",{}).get("records") or [];print(d[0]["id"] if d else "")' 2>/dev/null)
  if [ -n "$spu_id" ] && curl -fsS -m 2 "$YICHEN_API/api/mall/spus/$spu_id" 2>/dev/null \
    | python3 -c 'import json,sys;d=json.load(sys.stdin).get("data") or {};sys.exit(0 if d.get("skus") else 1)' 2>/dev/null; then
    printf '[e2e] 演示商品 #%s 详情已带 SKU\n' "$spu_id"
    break
  fi
done

# 演示数据由 SQL 直插，不带 spu_no / sku_no（编码在 M44 起由接口生成）；商品编码的启动补齐
# （ProductNoBackfillRunner）只跑在应用启动时，所以这里重启一次 app 让演示商品拿到编码，
# 否则「商品批量维护」回归看不到 SP0001xx 编码。
# 注意：`dev.sh demo` 每执行一次都会把商品重插回无编码状态，任何一次 demo 复位之后都要再补一次码
# （曾漏在「看板回归前复位演示数据」那次，导致后面依赖 sku_no 的补货回归整片失败）。
wait_product_codes() {
  printf '[e2e] 重启后端触发商品编码补齐 …\n'
  docker compose restart app >/dev/null 2>&1 || true
  # 判据不能只看 /api/ping：ApplicationRunner（补码）在 Web 起得来之后才跑，ping 通时可能还没补。
  # 补码是一条批量 UPDATE，所以「第一条演示商品带出 SP 编码」即可认为已完成。
  local enc_ready=0
  local i
  for i in $(seq 1 180); do
    if curl -fsS -m 2 "$YICHEN_API/api/mall/spus?pageSize=1" 2>/dev/null \
      | python3 -c 'import json,sys;d=json.load(sys.stdin).get("data",{}).get("records") or [];no=(d[0].get("spuNo") if d else "") or "";sys.exit(0 if no.startswith("SP") else 1)' 2>/dev/null; then
      enc_ready=1
      break
    fi
    sleep 1
  done
  if [ "$enc_ready" -ne 1 ]; then
    printf '[e2e] 重启后 180s 内未等到演示商品编码（补码未完成）\n' >&2
    exit 1
  fi
  printf '[e2e] 演示商品编码已补齐\n'
}

wait_product_codes

run() {
  local name="$1"
  shift
  printf '\n[e2e] ==== %s ====\n' "$name"
  LAST_SUITE="$name"
  # 逐套 tee 落盘：失败时 finish 从这里取断言，脚本输出仍然实时打到 CI 日志
  set +e
  python3 "$@" 2>&1 | tee "$E2E_LOG"
  local rc=${PIPESTATUS[0]}
  set -e
  return "$rc"
}

printf '\n[e2e] 开始 68 套端到端回归 …\n'
run "商城链路"   scripts/mall_e2e.py
run "会员链路"   scripts/member_e2e.py
run "评价链路"   scripts/comment_e2e.py
run "评价运营"   scripts/comment_ops_e2e.py
run "支付并发"   scripts/payment_concurrency_e2e.py
run "售后退款"   scripts/refund_e2e.py
run "售后 v2"   scripts/refund_v2_e2e.py
run "售后原因"   scripts/refund_reason_e2e.py
run "售后批量"   scripts/refund_batch_e2e.py
run "批量发货"   scripts/ship_batch_e2e.py
run "优惠券"     scripts/coupon_e2e.py
run "订单中心"   scripts/order_center_e2e.py
run "收藏足迹"   scripts/favorite_e2e.py
run "物流轨迹"   scripts/logistics_e2e.py
run "退货轨迹"   scripts/return_trace_e2e.py
run "运费规则"   scripts/freight_e2e.py
run "满减活动"   scripts/promotion_e2e.py
run "限时折扣"   scripts/flash_sale_e2e.py
# 商品编码与批量维护：建/改/删自己的用例商品与库存，收尾按 id 删干净，不影响后续 demo 复位
run "商品批量维护" scripts/product_bulk_e2e.py
run "会员积分"   scripts/points_e2e.py
run "评价激励"   scripts/comment_reward_e2e.py
run "会员签到"   scripts/sign_in_e2e.py
run "积分兑券"   scripts/point_exchange_e2e.py
# 支付对账只读库内支付单、按账期比渠道账单，收尾会把自己产生的批次作废，不影响后续套件
run "支付对账"   scripts/recon_e2e.py
# 看板要按「可售库存」取数，前面十套已经买掉不少库存，先复位演示数据保证有货可选
printf '\n[e2e] 看板回归前复位演示数据 …\n'
bash scripts/dev.sh demo
# 复位会把商品重插回无编码状态，后面几套（尤其补货）要读 sku_no，必须再补一次码
wait_product_codes
run "运营看板"   scripts/dashboard_e2e.py
# 多租户与多店铺入口放最后：它们会建临时店铺、切启停状态，收尾时把自己建的数据清理干净
run "多租户店铺" scripts/tenant_e2e.py
run "多店铺入口" scripts/shop_entry_e2e.py
run "跨店运营看板" scripts/shop_dashboard_e2e.py
# 店铺数据隔离自建甲乙两店（商品/买家/订单/售后/运营配置各做一遍再用另一家令牌去取），
# 收尾把自己建的数据删干净；放在多租户三套之后，语义上接着店铺体系走
run "店铺数据隔离" scripts/tenant_isolation_e2e.py
# 库存补货会临时把演示 SKU 库存调低/调零再恢复，放在看板与店铺系列之后，避免中途失败污染前面的取数
run "库存补货" scripts/replenish_e2e.py
# 采购到货接着补货跑：它要拿补货单做入库，同样只动演示 SKU 库存并在收尾还原
run "采购到货" scripts/replenish_receipt_e2e.py
# 供应商与拆单：临时建 3 家供应商挂到演示 SKU 上，验证三态赋值与按供应商拆单，
# 收尾删自己建的供应商并还原 SKU 的主供应商与库存
run "供应商与拆单" scripts/supplier_e2e.py
# 采购到货质检（M58）：需检 SKU 走「合格/让步/拒收」三数、免检 SKU 传三数被拒，
# 部分拒收/含让步/全拒收/全合格四种结论各走一遍，收尾删单并还原库存
run "采购到货质检" scripts/replenish_inspect_e2e.py
# 采购退货（M59）：拒收件退供应商走纯单据流（不动库存、不写库存流水），
# 覆盖可退额度递减 / 用尽 / 确认 / 取消释放 / 列表筛选，收尾删单并还原库存
run "采购退货" scripts/purchase_return_e2e.py
# 供应商对账（M60）：纯读汇总 —— 上面两套留下的到货/退货正好当数据源，
# 本套自己再造一单需检拒收并开退货单验证「已退含未确认占用」，收尾按本套单号删干净，
# 且断言清场后汇总与造数前基线深度相等（不锁全局数字，不误伤别的数据）
run "供应商对账" scripts/supplier_reconcile_e2e.py
# 采购金额（M61）：成本价 → 补货单快照 → 到货金额 → 对账/导出金额，三张单分别覆盖
# 「有价 / 未指定供应商 / 全缺价」三组；本套会临时改演示 SKU 成本价与主供应商，
# 收尾还原成本价/供应商/库存/规则，并断言清场后汇总与本套基线深度相等
run "采购金额" scripts/purchase_amount_e2e.py
# 库存盘点（M62）：账面快照 → 实盘 → 审核 → 按差异量 DELTA 调整；本套自建商品与 SKU，
# 覆盖三种范围、确认期间卖货不吞点差、零差异不写流水、盘亏超出可用整单拒绝，
# 收尾删单删流水删自建商品并断言汇总与本套基线深度相等
run "库存盘点" scripts/stocktake_e2e.py
# 盘点差异趋势（M63）：纯读三视图（月度趋势 / 商品差异排行 / 单 SKU 历史），零建表；
# 本套自建商品与 SKU，造 4 张跨月完成单（SQL 挪 finished_at）逐月做差，覆盖 months/limit 回落、
# 空月补零、净=盈−亏逐点、非完成单不进视图，收尾删单删流水删商品并断言趋势与基线深度相等
run "盘点差异趋势" scripts/stocktake_trend_e2e.py
# 盘点差异归因（M64）：原因字典（编码/名称/方向/排序校验 + 改名不改码 + 停用不收名称）→
# 逐行归类（十一类拒绝 + 已完成单后补 + 盘点中可归 + 空串清空）→ 归因汇总（与 trend 逐向交叉）。
# 本套自建商品 / 3 个字典码 / 5 张单，收尾按本套 id 删干净并断言汇总回本套基线深度相等
run "盘点差异归因" scripts/stocktake_reason_e2e.py
# 盘点点差解释（M65）：纯读零建表 —— 权限 / 不存在 / 结构 / 零变动 / 人工调整 / 下单锁定 /
# 支付扣减 / 取消回补 / 跨单盘点调整 / 已取消单可看 / 分桶顺序与文案 / limit 四档归一 /
# 21 条截断 / 已删商品 null / 清场。本套自建 2 SKU + 3 张单 + 2 单订单，收尾删单删流水删商品
run "盘点点差解释" scripts/stocktake_gap_e2e.py
# 库存周转与呆滞分析（M66）：纯读零 DDL —— 权限 / 基线做差 / 造 15 单销量把 5 个状态打满 /
# 排行行级口径 / 金额排序 / days·state·limit 三处归一 / 单 SKU 逐月点集与「抽屉与排行同窗口」/
# 退款不回退 / 下架不参与 / 缺价 null 不当 0 / 清场回基线。本套自建商品 5 SKU + 15 单
run "库存周转与呆滞" scripts/inventory_turnover_e2e.py
# 会员 RFM 分层（M67）：纯读零 DDL —— 权限 401/403 / 基线做差 / 造 1 商品 2 SKU + 8 个会员 22 单
# 打散 R·F·M / 全退单不进 F·M / 部分退款按净额 / 九群恒等式 / 阈值中位数与 SQL 独立复刻 /
# 清单排序与 limit 截断 / days·limit·months·segment 四处归一 / 画像月点集与最近订单 / 清场回基线
run "会员分群"   scripts/member_rfm_e2e.py
# 价格与让利复盘（M68）：纯读零 DDL —— 权限 401/403 / 基线做差 / 造 1 商品 2 SKU + 自建满减·
# 券·限时折扣 + 3 个会员 8 单覆盖 0~4 层叠加 / 部分退款按原单·全退单不计 / 逐单两条勾稽恒等式 /
# 概览·趋势·叠加三视图与 SQL 独立复刻 / 无让利基准与有让利客单 / 四类来源排行 / days·type·limit 归一
run "让利复盘"   scripts/discount_review_e2e.py
# 供应商交付绩效（M69）：纯读零建表（V47 加一列 expected_date）—— 权限 401/403 / 自建供应商把演示 SKU
# 临时挂过去（指标本套独享，可精确断言）/ 交期从空补一次·创建后不可改 / 准时·超期·未约定三种单 /
# 首到货取全量 MIN（一单两批只算一张）/ P50·P90 nearest-rank / 与对账同源 / 未指定组差量 /
# limit 与 days 归一 / 清场还原供应商·成本价·库存并回基线
run "供应商交付绩效" scripts/supplier_eval_e2e.py
# 供应商质量分级（M70）：纯读零 DDL —— 权限 401/403 / 自建 4 家供应商分挂 6 个演示 SKU（行指标本套独享）/
# 三分件数与三率（让步率单列、三率之和恒 100）/ A·B·C 与样本不足四档评级 / 退货建单即占额度 /
# 上一等长窗口环比（改善 / 恶化 / 无上期）与评级升降 / 最差行排行与 limit 边界 / detail 分月与让步行走廊 /
# 与 M69 同窗口七项对账 / days·limit 归一（abc 不落 500）/ 清场还原供应商·成本价·库存并回基线
run "供应商质量分级" scripts/supplier_quality_e2e.py
# 应付账期与付款计划（M71）：V48 加账期两列 + 付款两表 —— 权限 401/403 / 自建 2 家供应商（账期 30 / 0）
# 分挂 5 个演示 SKU + 1 个未指定 SKU / 到货即快照账期（改供应商账期不回刷、快照为空按 30 天兜底）/
# 一条应付 = 一张到货单（拒收件不进金额、一行缺价整单待补不给部分和）/ 逾期与账龄 5 桶（和 = 未付）/
# summary 有窗口而列表不设窗口 / 付款登记（超额·跨供应商·未指定·待补·重复行·未来时间全拒、不动库存不写流水）/
# 撤销后已付自动回落且重复撤销幂等 / 清场删付款与单并还原供应商·成本价·库存回基线
run "应付账期" scripts/payable_e2e.py
# 付款账户与资金流水（M72）：V49 建账户表 + 付款挂账户 —— 自动 AC+4 位编码（手填转大写、不得占号段、建后不可改码）/
# 名称同店唯一 / 银行必填开户行（现金·第三方传了也不留）/ 期初两位小数与不晚于今天 / 停用只禁新付款不动历史 /
# 余额现算不落列（期初 − 有效付款，撤销自动回加、允许负余额）/ 流水含已撤销行与区间 [from, to+1) /
# 付款落 account_name 快照（改名不回刷）/ 未指定账户只进全店已付（差量即未归户）/ 权限 401·403 与纯读 /
# 清场删账户·付款·到货并还原供应商·成本价·库存，KPI 六项回基线
run "资金账户" scripts/payable_account_e2e.py
# 资金日记账与收支对账（M73）：V50 账户挂渠道 + 支付单归户 + 费用表 —— 渠道只认 mock/wechat/alipay
# （大小写归一、同店一渠道一账户、清空=不收回款）/ 支付成功按渠道自动归户并落 account_name 快照 /
# 费用单号 FX+yyyyMMdd+6 位、科目只认内置 7 类、金额 >0 且两位小数不四舍五入、账户须启用、日期不晚于今天 /
# 账户名是快照（改名不回刷）/ 撤销原因必填·重复撤销幂等·已撤销不可编辑 / 余额四来源现算
# （期初 + 回款净额 − 有效付款 − 有效费用）/ 流水三来源合并 + source 过滤 / 日记账逐日不断档、
# 区间期末必须等于当前余额、from 早于期初日静默抬平、366 天上限 / 清场删费用与账户并断言 KPI 回基线
run "资金日记账" scripts/cash_journal_e2e.py
# 账户间转账与资金调拨（M74）：V51 建转账表 + 账户余额升级六来源 —— 自建 3 账户（A 基本户 / B 备用金 /
# C 停用）与若干张转账单，金额全由本套控制，断言一律「与本套基线做差」/ 建单校验 15 项（转出·转入·金额·
# 日期必填、金额 >0 且两位小数不四舍五入、≤99999999.99、同一账户、账户不存在·已停用、日期不晚于今天、
# 经办人 32 / 备注 200）/ 一张单覆盖双边：转出减转入增、全店余额合计不变、Σ转入 = Σ转出 /
# 两侧各一条 source=4「账户调拨」流水（方向相反、关联方是对方账户、refNo 是转账单号）+ 区间转入·转出分列 /
# 日记账当天一侧流出另一侧流入、区间期末 = 当前余额 / 撤销 0→1 条件更新：不删行不写反向流水、两侧余额回补、
# 重复撤销幂等且不改首次原因、撤销后流水仍留且标已撤销、KPI 只算有效单 / 账户改名不回刷单上名称快照 /
# 余额不足不拦（负余额交给页面）/ 清场按本套单号 in (...) 删转账并删自建账户，KPI 十三项深度回基线
run "账户转账" scripts/cash_transfer_e2e.py
# 资金日结快照与结账锁定（M75）：V52 建结账批次 + 逐账户快照两表 —— 单号 JS+yyyyMMdd+6 位、
# 区间两端含、不结未来账、最长 366 天、重叠预检整批拒绝、显式账户可含停用但全停用拒绝 /
# 快照五数（首日日初 / 流入流出 / 末日日末 / 五来源分项 / 天数）与日记账同一份 rangeSummary /
# 锁定按日且只认已结账：费用新增·编辑·撤销、转账（转出侧）、已结账日一律拒，文案含账户名·日期·单号 /
# 锁不阻断交易：已结账日回款只 skip 留在未归户 / 快照永不回写（SQL 直插跨期费用后 closing 不变、
# liveClosing 减、variance = 快照 − 实时，KPI 最近一期差异同步）/ 已结账末日次日的日初 = 快照期末 /
# 反结账只剥最后一期（更晚批次先拦）、原因必填 ≤100、幂等不覆盖原因、重开后可再记 /
# 导出 15 列 CSV 带 BOM / 清场删本套单据·费用·转账·账户并断言 KPI 深度回基线
run "期末结账" scripts/account_close_e2e.py
# 银行对账单与余额调节（M76）：multipart 导入预览/建批（表头 7 列、方向 1/2、金额>0 两位小数、
# 同文件流水号不重、≤2000 行、区间≤366 天、停用账户仅 warning）/ 批次号 BD+yyyyMMdd+6 位 /
# 自动勾对四数守恒（唯一候选·多候选留手工·无候选）/ 手工勾对（跨批次全局唯一、方向金额不符拒）/
# 调节表三算式（调整后银行 = 银行期末 − 银有账无、调整后账面 = 账面期末 − 账有银无、差额为二者之差）/
# 定稿两前置（缺余额·差额非 0）+ 定稿后勾对冻结 + 取消定稿幂等 / 删除两前置 / 导出 13 列带 BOM /
# 列表状态归一与区间重叠过滤 / 清场删本套批次·行·费用·账户并断言 KPI 深度回基线
run "银行对账" scripts/bank_statement_e2e.py
# 采购发票登记与三单匹配（M77）：待开票额 = 入库金额 − 其它有效发票已开 / 一单可多次开票 /
# 登记校验（发票号·日期·税率 0/6/9/13·同单重复·跨供应商·未指定供应商·超待开票额·同号有效票）/
# 金额服务端重算（不含税 = Σ 明细、税额 2 位 HALF_UP、价税合计 = 两者相加）/
# 作废 1 → 2 置状态（额度释放·可重登同号·幂等不覆盖原因）/ 三单价差（欠开为负·超开为正）/
# 金额待补（下单时缺成本价）不进清单且禁止开票 / 导出 12 列带 BOM / 不动库存与库存流水 /
# 清场删本套发票·到货·补货单据并断言汇总回基线
run "采购发票" scripts/purchase_invoice_e2e.py
# 订单开票（M78，销项）：可申请条件（未支付/他人/退款中拒）、抬头与税号/邮箱/类型校验、
# 金额=实付净额（含运费）服务端重算快照、同订单一张有效申请（撤销可重提）、管理端台账/KPI/详情/
# 开票（发票号·日期严格解析·不晚于今天）/驳回、申请后退款开票被拒且文案带新金额、导出 14 列带 BOM（M81）、
# 清场删本套申请行并断言 KPI 五项回基线
run "订单开票" scripts/order_invoice_e2e.py
# 见票付款（M79）：开关挂供应商、付款上限 min(应付, 已开票) − 已付、票作废回落、关开关立即回老规则
run "见票付款" scripts/pay_requires_invoice_e2e.py
# 销项发票红冲（M81）：只有已开票+已退款可冲、额度 = max(min(票面, 退款合计) − 已红冲, 0)、
# 金额 0/负/三位小数被拦·超额文案带可红冲额、红字票号 2~64/日期严格解析不晚于今天/原因 2~100、
# 二次退款额度变大再冲满转已红冲、红冲不改票面与票状态、台账/详情/KPI/买家侧/导出 14 列、
# 清场删本套红冲与申请行并断言 KPI 七项回基线
run "销项发票红冲" scripts/order_invoice_red_e2e.py
# 采购红字发票（M82）：逐行红冲（额度落在蓝字明细行 red_amount，不按比例摊分）、行额 ≤ 已开 − 已冲、
# 跨票行·重复行·0 额·超可冲·头金额不符·红字票号 1/65 字·同号重复·未来日期·早于原票·作废票拒、
# 两冲累加转全额红冲、红冲不改票面与票状态、一处改六处生效（可开票清单/待开票合计/见票付款上限/台账/汇总/导出 14 列）、
# 不动库存与库存流水、匿名 401 会员 403、清场删本套两表与单据并断言汇总回基线
run "采购红字发票" scripts/purchase_invoice_red_e2e.py
# GR/IR 差额溯源（M83，纯读零 DDL）：五金额（应付/净开票/已被票覆盖/未开票/超开票）+
# 五计数 + 未开票账龄四档 + 逐供应商小计；合计一律「行求和」、两恒等式、账龄四档和 = 未开票、
# 后三档和 = over30；五状态（未开/部分/开满/超开/缺价）、红冲后净额回落、成本价快照下调造超开、
# 筛选（供应商含 supplierId=0 未指定·区间·关键词·状态·limit 与 truncated）、日期三类报错、
# 导出 12 列带 BOM（缺价空串）、只读（前后库存与流水不变）、匿名 401 会员 403、
# 清场删本套发票·红冲·到货·补货并断言汇总回基线
run "GR/IR 差额溯源" scripts/gr_ir_trace_e2e.py
# 供应商预付与付款冲抵 + 预付款退回（M84/M85）：八来源余额（登记预付即扣钱·付款冲抵不改余额·
# 作废未冲抵回升·撤销付款归还·退回流入·撤销退回回落）、冲抵上限 ≤ amount−used−refunded、
# 用尽自动「已用完」、作废收紧为 used=0 且 refunded=0、退回额度与逐字文案（可退余额带单号两数）、
# 全退转「4 已退回」·撤销退回回「有效」·重复撤销幂等、账户流水 source=5 预付支出 / source=7 预付退回、
# 列表/筛选/KPI 六数、options 只出可退>0、导出 14 列带 BOM、已结账期的预付与退回被拒、
# 结账快照 prepaid_amount + prepaid_refund_amount、清场删本套预付·退回·付款·到货·补货·账户·供应商
run "供应商预付" scripts/prepayment_e2e.py
# 售后超时自动关闭（M86）：预览默认 dryRun 只读（closed 恒 0、状态与额度原地不动）、
# 锚点 6 天未满 / 7 天到期日当天都不关、5 待商家收货与 8 待买家补款不扫、
# 执行转 9 且 close_reason/close_time/operator=system:timeout 落库、额度释放、
# 整单售后订单退回申请前状态、不写库存流水、同一明细可再申请、二次执行幂等、
# 匿名 401 会员 403；收尾删本套 5 单与售后单并把库存/关闭计数/流水总数断回基线。
# 放在最后第二套：它会执行真实关闭，不能让同库里其它套件残留的 4 单被顺手关掉
run "售后超时关闭" scripts/after_sale_timeout_e2e.py
# 售后退款归因（M87，纯读零建表）：只计 0/1/4/5/6/7/8（拒绝/撤销/超时关闭不计）、按申请时间归集、
# 换货金额恒 0 但计件、两套金额（实退 vs 商品）不互折、SQL 层把失效原因码归一为未分类、
# 原因按件数降序且未分类恒最后、占比合计 100、三恒等式、SKU 排行件数主排序（换货 0 元也排得上）、
# 最常见原因并列取小、主供应商快照、amountTotal 不受 keyword/limit 影响、时间锚点与窗口、
# 导出 9 列带 BOM 且同 SKU 同原因聚一行、参数边界与匿名 401 会员 403、
# 清场删本套三单·订单·夹具商品并断言概览六项回基线
run "售后归因" scripts/refund_analysis_e2e.py
# 店铺生命周期会重建 app 容器验证真实巡检任务（带短轮询再恢复默认），因此排在最后第二套
run "店铺生命周期" scripts/tenant_expire_e2e.py
# 定时任务台账（M88）：四卡固定顺序与成功率口径（不是流水行数）、手动触发留痕（空跑也写）、
# 有影响关单/确认收货（前移 created_at / ship_time 造条件，谁触发都算通过）、
# 子店跑全局任务 403 且不写流水、未知编码与越界参数、导出 10 列带 BOM、
# 清场删本套订单与流水并把库存/流水条数断回基线。
# 它会真的手动执行四个任务（关单、确认收货、关售后、店铺到期），所以放在最后一套
run "定时任务台账" scripts/job_run_e2e.py

# 操作审计留痕（M89）：12 个打点里覆盖 7 个动作（改成本价 / 调库存含失败 / 批量调库存整批 1 条 /
# 优惠券启停 / 手动跑任务 / 店铺启停 / 售后拒绝），列表筛选与分页、概览与 SQL 逐项对账、
# 动作清单固定序、子店留痕与平台互不可见、导出 12 列表头与 status 中文化；
# 清场按基线 id 删净 type=4 人工调整流水（那些没有 order_no，只按单号删会漏）。
# 它会停用/启用子店、拒绝一张真实售后单，所以排在定时任务之后
run "操作审计留痕" scripts/oper_log_e2e.py

# 管理端权限（M91）：11 组 26 点目录与超管全放行、角色编码/名称/备注七类校验、大写转小写与改码无效、
# 权限整组覆盖去重与未知码整单拒绝、管理员整组覆盖幂等、非超管按点放行与 403 文案带中文名（code）、
# 发货落 order:ship 调库存落 stock:adjust、多角色并集去重与停用角色不参与、不能改自己/超管不分配/
# 内置不可删/有绑定不可删、未登记段兜底 rbac:manage、无令牌 401 与会员令牌 403。
# 它自建角色与管理员并在清场后断回四表基线
run "管理端权限" scripts/rbac_e2e.py

# 写接口幂等键（M90）：同键下单两次只 1 单且逐字节回放、同键不同体 409、并发同键 1 成功 1 冲突、
# 业务失败释放占位（改体同键可重试）、领券/支付/售后三端点同键回放、跨用户与跨接口不串、
# 头格式 15/65 位与非法字符 400、GET 带键不落表、悬挂占位 409 与过期行物理删后重新占用（id 变化）。
# 它会把库存锁定量与订单数造起来再清场断回基线，放在最后
run "写接口幂等键" scripts/idempotency_e2e.py

# 数据一致性巡检（M92，只读零建表）：鉴权三态、清单 15 项固定序与七域级别、两条阈值项带「当前判定线」、
# 选跑/去重保序/空数组等于全跑/未知编码整单拒绝、一次造齐 13 类违规让 15 项**全部**命中（逐项与基线做差
# 断言 +1，证明每条 SQL 判定方向正确）、样本 ≤5 条且带 overflow/over_locked 派生列与 id 倒序、
# 手动执行写台账（affectedCount=违规项数、概览第五张卡「一致性巡检」）、清场后 15 项回基线且摘要「15 项全部通过」。
# 它只读业务表（造数行全部自己插、清场自己删），不与其它套件抢写，放在最后
run "一致性巡检" scripts/consistency_e2e.py

# 站内通知中心（M93）：会员下单支付 / 首发发货 / 退货退款同意与收货 / 仅退款 五个触发点各落一条，
# 追加包裹不重发、游客不发、跨会员不可见、标记已读幂等、管理端台账四类过滤与摘要口径；
# 它自己造 6 单 + 2 张售后并全部清场（订单/售后/支付单/流水/通知/库存快照），排在巡检之后收尾
run "站内通知中心" scripts/notice_e2e.py

# 商品咨询（M94）：匿名/游客被拒 + 四类提问校验文案、同会员同商品只留一条待回复、
# 我的咨询隔离与主图、公开「问大家」未回复不出/回复后出且不含 memberId、台账四类筛选与
# 区间汇总的 replyRate/avgReplyHours 空值口径、回复幂等不重发通知、关闭后不能再回。
# 自建 3 商品 4 SKU + 2 会员，收尾删咨询/咨询通知/商品并断言两个总数回基线
run "商品咨询" scripts/consult_e2e.py

printf '\n[e2e] 全部回归通过 ✅\n'
