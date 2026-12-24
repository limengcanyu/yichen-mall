#!/usr/bin/env bash
# M10-1 性能基线：一键跑完「起压测环境 → 灌数据集 → 四场景压测 → 取慢查询/EXPLAIN → 收尾」
#
#   bash scripts/load/run.sh              # 完整跑一轮（约 12 分钟）
#   bash scripts/load/run.sh --skip-build # 镜像已是最新，跳过重建
#   bash scripts/load/run.sh --keep       # 跑完保留 perf-app 与 yichen_mall_perf，便于排障
#   bash scripts/load/run.sh --spus 500 --vus 10 --hold 20s   # 冒烟：小数据集 + 低并发 + 短稳态
#   bash scripts/load/run.sh --skip-build --only list --keep  # 只压一个场景（改完列表代码后的定向验收）
#
# 隔离承诺：只动 yichen_mall_perf 库、Redis db 5、perf-app 容器（:8092）；
# 演示库 yichen_mall、8081/8082/8083、app/web/app-ui 容器一律不碰。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/.perf-out"
BASE="http://127.0.0.1:8092"
COMPOSE=(docker compose -f "$ROOT/docker-compose.yml" -f "$ROOT/docker-compose.perf.yml" --profile perf)
K6_IMAGE="${K6_IMAGE:-grafana/k6:0.54.0}"
MYSQL_CT="yichen-mall-mysql-1"

SPUS=5000
VUS=50
HOLD=120s
SKIP_BUILD=0
KEEP=0
ONLY="tree,list,detail,order"

while [ $# -gt 0 ]; do
  case "$1" in
    --skip-build) SKIP_BUILD=1 ;;
    --keep) KEEP=1 ;;
    --spus) SPUS="$2"; shift ;;
    --vus) VUS="$2"; shift ;;
    --hold) HOLD="$2"; shift ;;
    --only) ONLY="$2"; shift ;;
    -h|--help) sed -n '2,14p' "$0"; exit 0 ;;
    *) echo "未知参数：$1" >&2; exit 1 ;;
  esac
  shift
done

log() { printf '\033[36m[load]\033[0m %s\n' "$*"; }
die() { printf '\033[31m[load] %s\033[0m\n' "$*" >&2; exit 1; }

mysql_exec() { docker exec -i "$MYSQL_CT" mysql -uroot "$@"; }

cleanup() {
  local code=$?
  if [ "$KEEP" -eq 1 ]; then
    log "已按 --keep 保留 perf-app 与 yichen_mall_perf（清理命令见 docker-compose.perf.yml 头部）"
    return $code
  fi
  log "收尾：删 perf-app、删压测库、清 Redis db 5"
  # 只删 perf-app 这一个容器：不能用 `compose down`，那会把演示栈（app/web/mysql…）一起停掉
  "${COMPOSE[@]}" rm -sf perf-app >/dev/null 2>&1 || true
  mysql_exec -e "DROP DATABASE IF EXISTS yichen_mall_perf" >/dev/null 2>&1 || true
  docker exec yichen-mall-redis-1 redis-cli -n 5 flushdb >/dev/null 2>&1 || true
  return $code
}
trap cleanup EXIT

# ---------- 0. 前置检查 ----------
command -v docker >/dev/null || die "未安装 docker"
docker ps --format '{{.Names}}' | grep -qx "$MYSQL_CT" \
  || die "MySQL 容器 $MYSQL_CT 未运行，先执行 ./scripts/dev.sh start"
mkdir -p "$OUT"

if [ "$SKIP_BUILD" -eq 0 ]; then
  log "重建 app 镜像（保证 perf-app 与演示环境同源、含最新迁移）"
  (cd "$ROOT" && ./scripts/dev.sh rebuild app)
fi

log "拉取 k6 镜像 $K6_IMAGE"
docker pull -q "$K6_IMAGE" >/dev/null || die "k6 镜像拉取失败，检查网络或设置 K6_IMAGE"

# ---------- 1. 起压测环境 ----------
log "创建压测库并启动 perf-app（:8092）"
mysql_exec -e "CREATE DATABASE IF NOT EXISTS yichen_mall_perf DEFAULT CHARSET utf8mb4 COLLATE utf8mb4_unicode_ci"
"${COMPOSE[@]}" up -d perf-app >/dev/null

log "等待 perf-app 健康（Flyway 建表 + Spring 启动，最多 180s）"
for i in $(seq 1 60); do
  if curl -fsS "$BASE/api/ping" >/dev/null 2>&1; then break; fi
  [ "$i" -eq 60 ] && die "perf-app 启动超时，看日志：${COMPOSE[*]} logs perf-app"
  sleep 3
done
log "perf-app 就绪：$(curl -fsS "$BASE/api/ping")"

# ---------- 2. 灌数据集 ----------
log "生成并导入数据集（$SPUS 个 SPU / $((SPUS * 3)) 个 SKU）"
python3 "$ROOT/scripts/load/gen_dataset.py" --spus "$SPUS" > "$OUT/dataset.sql"
docker exec -i "$MYSQL_CT" mysql -uroot -D yichen_mall_perf < "$OUT/dataset.sql"
mysql_exec -D yichen_mall_perf -N -e \
  "SELECT CONCAT('SPU=', (SELECT COUNT(*) FROM pms_spu), ' SKU=', (SELECT COUNT(*) FROM pms_sku))" \
  | tee "$OUT/dataset-count.txt"

# ---------- 3. 开始采样（主机资源 + 慢 SQL） ----------
log "开启慢查询日志（阈值 100ms，仅压测期间）"
mysql_exec -e "SET GLOBAL slow_query_log='ON'; SET GLOBAL long_query_time=0.1; SET GLOBAL log_output='TABLE';"
mysql_exec -e "TRUNCATE performance_schema.events_statements_summary_by_digest"
mysql_exec -e "TRUNCATE mysql.slow_log"

: > "$OUT/docker-stats.csv"
( while true; do
    docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}}' \
      | grep -E 'yichen-mall-(app|mysql)-1|perf-app' >> "$OUT/docker-stats.csv" || true
    sleep 5
  done ) &
STATS_PID=$!
trap 'kill "$STATS_PID" 2>/dev/null || true; cleanup' EXIT

# ---------- 4. 四个场景 ----------
run_k6() {
  local script="$1" name="$2"; shift 2
  log "压测场景 $name"
  docker run --rm -i --network host \
    -v "$ROOT/scripts/load/k6:/scripts" -v "$OUT:/out" \
    "$K6_IMAGE" run "/scripts/$script" -e "BASE=$BASE" -e "VUS=$VUS" -e "HOLD=$HOLD" "$@" \
    --summary-export "/out/$name-summary.json" 2>&1 | tee "$OUT/$name.log" | tail -40
}

# --only 逗号分隔，只跑关心的场景（改完某个接口后的定向验收，不必等满 12 分钟）
for scenario in $(echo "$ONLY" | tr ',' ' '); do
  case "$scenario" in
    tree)   run_k6 browse.js tree   -e SCENARIO=tree ;;
    list)   run_k6 browse.js list   -e SCENARIO=list ;;
    detail) run_k6 browse.js detail -e SCENARIO=detail ;;
    order)  run_k6 order.js  order ;;
    *)      die "未知场景：$scenario（可选 tree,list,detail,order）" ;;
  esac
done

# ---------- 5. 慢查询与索引证据 ----------
log "导出 Top 慢 SQL（按累计耗时）"
mysql_exec -N -D yichen_mall_perf -e "
  SELECT ROUND(SUM_TIMER_WAIT/1e9, 1) AS total_ms, COUNT_STAR AS calls,
         ROUND(AVG_TIMER_WAIT/1e9, 2) AS avg_ms, LEFT(DIGEST_TEXT, 200) AS sql_digest
  FROM performance_schema.events_statements_summary_by_digest
  WHERE SCHEMA_NAME='yichen_mall_perf'
  ORDER BY SUM_TIMER_WAIT DESC LIMIT 15;" | tee "$OUT/slow-top15.txt" >/dev/null

log "记录慢日志条数"
mysql_exec -D yichen_mall_perf -N -e "SELECT COUNT(*) FROM mysql.slow_log" | tee "$OUT/slow-log-count.txt"

log "执行 EXPLAIN 复核（scripts/load/explain.sql）"
docker exec -i "$MYSQL_CT" mysql -uroot -D yichen_mall_perf < "$ROOT/scripts/load/explain.sql" > "$OUT/explain.txt" 2>&1
mysql_exec -e "SET GLOBAL slow_query_log='OFF'"

# ---------- 6. 汇总 ----------
kill "$STATS_PID" 2>/dev/null || true
trap cleanup EXIT

{
  echo "日期：$(date '+%Y-%m-%d %H:%M:%S %Z')"
  echo "机器：$(sysctl -n machdep.cpu.brand_string 2>/dev/null || uname -m) / $(sysctl -n hw.ncpu 2>/dev/null || nproc) 核 / $(( $(sysctl -n hw.memsize 2>/dev/null || echo 0) / 1073741824 )) GB"
  echo "k6：$K6_IMAGE"
  echo "并发：$VUS VU，阶段 30s 爬坡 + $HOLD 稳态 + 30s 收尾
场景：$ONLY"
  echo "数据集：$(cat "$OUT/dataset-count.txt")"
} | tee "$OUT/env.txt"

log "完成。原始产物在 $OUT/"
log "  *.log            各场景 k6 输出（含分位数）"
log "  *-summary.json   k6 结构化汇总"
log "  slow-top15.txt   慢 SQL Top 15"
log "  explain.txt      EXPLAIN 复核"
log "  docker-stats.csv 压测期间 CPU/内存采样"
