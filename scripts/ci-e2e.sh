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
#      coupon / order-center / favorite / logistics / freight / promotion / dashboard 十五套回归（任一失败即整体失败）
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

finish() {
  local rc=$?
  trap - EXIT
  if [ "$rc" -ne 0 ]; then
    printf '\n[e2e] 回归失败（exit %s），输出容器日志 …\n' "$rc"
    docker compose logs --tail=200 2>/dev/null || true
  fi
  # 复位演示数据，避免测试商品/订单污染下一次运行（容器仍在时执行）
  if docker compose ps --status running --services 2>/dev/null | grep -qx mysql; then
    printf '\n[e2e] 复位演示数据 …\n'
    bash scripts/dev.sh demo || true
  fi
  printf '\n[e2e] 清理容器与数据卷 …\n'
  docker compose down -v --remove-orphans 2>/dev/null || true
  exit "$rc"
}
trap finish EXIT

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

run() {
  printf '\n[e2e] ==== %s ====\n' "$1"
  shift
  python3 "$@"
}

printf '\n[e2e] 开始 16 套端到端回归 …\n'
run "商城链路"   scripts/mall_e2e.py
run "会员链路"   scripts/member_e2e.py
run "评价链路"   scripts/comment_e2e.py
run "评价运营"   scripts/comment_ops_e2e.py
run "支付并发"   scripts/payment_concurrency_e2e.py
run "售后退款"   scripts/refund_e2e.py
run "售后 v2"   scripts/refund_v2_e2e.py
run "售后原因"   scripts/refund_reason_e2e.py
run "优惠券"     scripts/coupon_e2e.py
run "订单中心"   scripts/order_center_e2e.py
run "收藏足迹"   scripts/favorite_e2e.py
run "物流轨迹"   scripts/logistics_e2e.py
run "运费规则"   scripts/freight_e2e.py
run "满减活动"   scripts/promotion_e2e.py
run "限时折扣"   scripts/flash_sale_e2e.py
# 看板要按「可售库存」取数，前面十套已经买掉不少库存，先复位演示数据保证有货可选
printf '\n[e2e] 看板回归前复位演示数据 …\n'
bash scripts/dev.sh demo
run "运营看板"   scripts/dashboard_e2e.py

printf '\n[e2e] 全部回归通过 ✅\n'
