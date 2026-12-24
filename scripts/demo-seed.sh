#!/usr/bin/env bash
# 演示态一键播种：把库变成「面试/录屏可讲解」的样子。
#
#   ./scripts/demo-seed.sh
#
# 做四件事（每步都幂等，可反复执行）：
#   1. 栈没起就 dev.sh start；商品为空就 dev.sh demo（复位商品种子）
#   2. 跑 scripts/demo_seed.py —— 走真实接口造会员/地址/购物车/订单/售后/子店/活动
#   3. docker compose restart app —— 让启动时的商品编码补齐跑一次（SP/SKU 编码）
#   4. 打印演示账号与入口
#
# 与 dev.sh reset 的分工：reset 是「把库清空重来」，本脚本是「不清库、把演示态补齐」。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

C_OK=$'\033[32m'; C_WARN=$'\033[33m'; C_ERR=$'\033[31m'; C_DIM=$'\033[2m'; C_END=$'\033[0m'
ok()   { printf '%s✔%s %s\n' "$C_OK" "$C_END" "$*"; }
warn() { printf '%s!%s %s\n' "$C_WARN" "$C_END" "$*"; }
err()  { printf '%s✘%s %s\n' "$C_ERR" "$C_END" "$*" >&2; }
dim()  { printf '%s%s%s\n' "$C_DIM" "$*" "$C_END"; }

API_PORT="${API_PORT:-8081}"
ADMIN_PORT="${ADMIN_PORT:-8082}"
APP_PORT="${APP_PORT:-8083}"
export YICHEN_API="${YICHEN_API:-http://localhost:$API_PORT}"
export YICHEN_ADMIN_PASSWORD="${YICHEN_ADMIN_PASSWORD:-yichen123}"

running() { docker compose ps --status running --services 2>/dev/null | grep -qx "$1"; }

# 1. 栈
if ! running mysql || ! running app; then
  warn "MySQL / app 未运行，先执行 ./scripts/dev.sh start"
  "$ROOT/scripts/dev.sh" start
fi

if ! running mysql; then
  err "MySQL 仍不可用，先排查 ./scripts/dev.sh logs mysql"
  exit 1
fi

count=$(docker compose exec -T mysql mysql -uroot -N -B -e \
  'SELECT COUNT(*) FROM yichen_mall.pms_spu' 2>/dev/null | tr -d '\r' || true)
if [ -z "${count:-}" ] || [ "$count" = "0" ]; then
  dim "商品表为空，先复位商品种子 …"
  "$ROOT/scripts/dev.sh" demo
fi

# 2. 业务演示数据
printf '\n%s演示态播种 …%s\n\n' "$C_DIM" "$C_END"
python3 "$ROOT/scripts/demo_seed.py"

# 3. 商品编码补齐只在应用启动时跑一次；接口造数据不涉及新商品，
#    但 dev.sh demo 复位过商品，仍重启一次确保编码齐全（快，约 20s）。
printf '\n'
dim "重启后端以补齐商品编码 …"
docker compose restart app >/dev/null
for _ in $(seq 1 60); do
  if curl -fsS "$YICHEN_API/api/ping" >/dev/null 2>&1; then break; fi
  sleep 1
done
if curl -fsS "$YICHEN_API/api/ping" >/dev/null 2>&1; then
  ok "后端已就绪"
else
  warn "后端未在 60s 内就绪，稍后看 ./scripts/dev.sh logs app"
fi

printf '\n'
ok "演示态就绪"
dim "买家 H5   http://localhost:$APP_PORT/       会员 13900008888 / yichen123"
dim "管理后台  http://localhost:$ADMIN_PORT/     admin / $YICHEN_ADMIN_PASSWORD"
dim "子店      云栖生活馆 code=yunqi（管理端店铺页可看）"
dim "讲解脚本 docs-site/guide/demo.md（20 分钟演示导览）"
printf '\n'
