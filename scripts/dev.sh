#!/usr/bin/env bash
# 易宸商城 · 本地一键启停（Docker Compose 单入口）
#
# 启动/停止全部通过 docker compose 完成，脚本不再直接跑 java / vite，
# 也不再管 pid 文件和端口 kill —— 容器由 Docker 负责生命周期。
#
# 用法：
#   ./scripts/dev.sh                 启动全部服务（= start）
#   ./scripts/dev.sh start [服务…]   构建并启动全部或指定服务
#   ./scripts/dev.sh stop            停止容器（容器与数据都保留，再 start 秒起）
#   ./scripts/dev.sh down            移除容器与网络（数据卷保留）
#   ./scripts/dev.sh restart [服务…] 重启容器（不重建镜像）
#   ./scripts/dev.sh rebuild [服务…] 重新构建镜像后启动（改代码后用这个）
#   ./scripts/dev.sh status          查看容器状态 + 各端口探活
#   ./scripts/dev.sh logs [服务…]    跟踪日志（默认 app）
#   ./scripts/dev.sh clean           停止并删除数据卷（清空数据，二次确认）
#   ./scripts/dev.sh reset [-y]      清空数据卷并重新初始化（-y 跳过确认）
#   ./scripts/dev.sh demo            复位演示数据（回归跑完留下的测试商品会被下架）
#
# 服务名：mysql redis s3 app web app-ui
# 端口：API 8081 / 管理后台 8082 / 买家前台 8083
#       MySQL 13306 / Redis 16380 / S3 9000（控制台 9001）
#
# 等价的裸命令：docker compose up -d --build / docker compose down

set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 1

API_PORT=8081
ADMIN_PORT=8082
APP_PORT=8083
S3_PORT=9000
MYSQL_PORT=13306
REDIS_PORT=16380

C_OK=$'\033[32m'; C_WARN=$'\033[33m'; C_ERR=$'\033[31m'; C_DIM=$'\033[2m'; C_END=$'\033[0m'
ok()   { printf '%s✔%s %s\n' "$C_OK" "$C_END" "$1"; }
warn() { printf '%s!%s %s\n' "$C_WARN" "$C_END" "$1"; }
err()  { printf '%s✘%s %s\n' "$C_ERR" "$C_END" "$1"; }
dim()  { printf '%s%s%s\n' "$C_DIM" "$1" "$C_END"; }

ensure_docker() {
  if docker info >/dev/null 2>&1; then return 0; fi

  if [ "$(uname -s)" = "Darwin" ] && [ -d "/Applications/Docker.app" ]; then
    warn "Docker 未运行，正在启动 Docker Desktop …"
    open -a Docker >/dev/null 2>&1 || true
    local i=0
    while [ "$i" -lt 60 ]; do
      docker info >/dev/null 2>&1 && { ok "Docker 已就绪"; return 0; }
      i=$((i+1)); sleep 2
    done
  fi

  err "Docker 不可用，请先启动 Docker Desktop 后重试"
  return 1
}

ensure_compose() {
  if ! docker compose version >/dev/null 2>&1; then
    err "未检测到 docker compose（v2）。请升级 Docker Desktop 或安装 compose 插件"
    return 1
  fi
}

wait_http() { # $1=url $2=秒数
  local url=$1 limit=${2:-90} i=0
  while [ "$i" -lt "$limit" ]; do
    curl -fsS -m 2 -o /dev/null "$url" 2>/dev/null && return 0
    i=$((i+1)); sleep 1
  done
  return 1
}

wait_ready() { # $1=后端超时秒数
  local limit=${1:-180}
  dim "等待后端 /api/ping 就绪 …"
  if wait_http "http://localhost:$API_PORT/api/ping" "$limit"; then
    ok "后端已就绪"
  else
    warn "后端 ${limit}s 内未就绪，用 ./scripts/dev.sh logs app 查看原因"
    return 1
  fi
  wait_http "http://localhost:$ADMIN_PORT/" 60 && ok "管理后台已就绪" || warn "管理后台未就绪"
  wait_http "http://localhost:$APP_PORT/" 60 && ok "买家前台已就绪" || warn "买家前台未就绪"
}

# Flyway 只负责表结构（见 yichen-mall-server/src/main/resources/db/migration），
# 演示数据是 seed 数据：只有商品表为空（全新库）时才播种，已有数据的环境不会被覆盖。
# 想强制复位演示数据用 ./scripts/dev.sh demo。
seed_demo_if_empty() {
  local sql="$ROOT/scripts/demo_data.sql" count
  [ -f "$sql" ] || { warn "缺少 $sql，跳过演示数据"; return 0; }
  docker compose ps --status running --services 2>/dev/null | grep -qx mysql || return 0
  count=$(docker compose exec -T mysql mysql -uroot -N -B -e \
    'SELECT COUNT(*) FROM yichen_mall.pms_spu' 2>/dev/null | tr -d '\r')
  # 表还没建出来（迁移失败/后端未就绪）时不动手
  [ -n "$count" ] || return 0
  [ "$count" = "0" ] || return 0
  printf '\n首次启动：导入演示数据 …\n'
  if docker compose exec -T mysql mysql -uroot --default-character-set=utf8mb4 <"$sql"; then
    ok "演示数据已导入"
  else
    warn "演示数据导入失败，可稍后手动执行 ./scripts/dev.sh demo"
  fi
}

print_access() {
  printf '\n'
  ok "买家前台  http://localhost:$APP_PORT"
  ok "管理后台  http://localhost:$ADMIN_PORT   (admin / yichen123)"
  ok "API 探活  http://localhost:$API_PORT/api/ping"
  ok "S3 控制台 http://localhost:9001          (yichen / 见 compose 默认)"
  printf '\n'
  dim "查看状态：./scripts/dev.sh status"
  dim "跟踪日志：./scripts/dev.sh logs app"
  dim "停止服务：./scripts/dev.sh stop"
  printf '\n'
}

do_start() {
  ensure_docker || return 1
  ensure_compose || return 1

  printf '\n%s易宸商城 · 启动（docker compose up -d --build）%s\n\n' "$C_DIM" "$C_END"
  docker compose up -d --build "$@"
  local rc=$?
  if [ $rc -ne 0 ]; then
    err "docker compose up 失败（退出码 $rc），请查看上面的输出"
    return $rc
  fi

  local ready=0
  wait_ready || ready=1
  if [ "$ready" -eq 0 ]; then seed_demo_if_empty; fi
  print_access
  return $ready
}

do_stop() {
  ensure_docker || return 1
  printf '\n停止容器（数据保留）…\n'
  docker compose stop "$@"
  docker compose ps -a
  printf '\n'
  dim "再次启动：./scripts/dev.sh start   （数据与镜像都在，秒级恢复）"
  dim "彻底移除：./scripts/dev.sh down    （保留数据卷）"
  printf '\n'
}

do_down() {
  ensure_docker || return 1
  printf '\n移除容器与网络（数据卷保留）…\n'
  docker compose down --remove-orphans "$@"
  ok "已 down，数据仍在 Docker 卷中"
  printf '\n'
}

do_restart() {
  ensure_docker || return 1
  printf '\n重启容器 …\n'
  docker compose restart "$@"
  docker compose ps
  printf '\n'
  wait_ready 120
}

do_rebuild() {
  ensure_docker || return 1
  printf '\n重新构建镜像 …\n'
  docker compose build "$@" || { err "构建失败"; return 1; }
  docker compose up -d --no-deps "$@" || { err "启动失败"; return 1; }
  ok "已重建并启动"
  printf '\n'
  wait_ready
}

do_status() {
  ensure_docker || return 1
  printf '\n'
  docker compose ps
  printf '\n'
  probe() { # $1=名称 $2=url
    local code
    code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' "$2" 2>/dev/null)
    # S3 对未签名请求返回 403，只要有响应就说明服务活着，因此接受 2xx~4xx
    if [ -n "$code" ] && [ "$code" -ge 200 ] && [ "$code" -lt 500 ]; then
      printf '%s✔%s %-12s %s\n' "$C_OK" "$C_END" "$1" "$2"
    else
      printf '%s✘%s %-12s %s\n' "$C_ERR" "$C_END" "$1" "$2"
    fi
  }
  probe "后端"     "http://localhost:$API_PORT/api/ping"
  # 管理端点在独立端口（容器内 8091），宿主机不发布，只能 exec 进容器探活
  local mgmt
  mgmt=$(docker compose exec -T app curl -fsS -m 3 http://127.0.0.1:8091/actuator/health 2>/dev/null | tr -d '\r')
  case "$mgmt" in
    *'"status":"UP"'*) printf '%s✔%s %-12s %s\n' "$C_OK" "$C_END" "健康检查" "app:8091/actuator/health" ;;
    *)                 printf '%s✘%s %-12s %s\n' "$C_ERR" "$C_END" "健康检查" "app:8091/actuator/health" ;;
  esac
  probe "管理后台" "http://localhost:$ADMIN_PORT/"
  probe "买家前台" "http://localhost:$APP_PORT/"
  probe "对象存储" "http://localhost:$S3_PORT/health"
  printf '\n'
  dim "MySQL 宿主机端口 ${MYSQL_PORT} / Redis ${REDIS_PORT}（容器内仍是 3306 / 6379）"
  local schema_ver
  schema_ver=$(docker compose exec -T mysql mysql -uroot -N -B \
    -e 'SELECT version FROM yichen_mall.flyway_schema_history WHERE success = 1 ORDER BY installed_rank DESC LIMIT 1' 2>/dev/null | tr -d '\r')
  [ -n "$schema_ver" ] && [ "$schema_ver" != "NULL" ] && dim "schema 版本：V${schema_ver}（Flyway 管理）"
  printf '\n'
}

do_logs() {
  ensure_docker || return 1
  if [ $# -eq 0 ]; then set -- app; fi
  docker compose logs -f --tail=100 "$@"
}

purge_volumes() {
  docker compose down -v --remove-orphans
  rm -rf "$ROOT/uploads"
  mkdir -p "$ROOT/uploads"
}

confirm_wipe() {
  printf '\n%s警告：以下操作会删除 MySQL/Redis/对象存储的全部数据卷，数据不可恢复。%s\n' "$C_ERR" "$C_END"
  dim "  卷：mysql-data / redis-data / upload-data / minio-data"
  printf '确认清空请输入 yes：'
  local answer=""
  read -r answer || true
  if [ "$answer" != "yes" ]; then
    warn "已取消"
    return 1
  fi
}

do_demo() {
  ensure_docker || return 1
  local sql="$ROOT/scripts/demo_data.sql"
  [ -f "$sql" ] || { err "缺少 $sql"; return 1; }
  if ! docker compose ps --status running --services 2>/dev/null | grep -qx mysql; then
    err "MySQL 容器未运行，先执行 ./scripts/dev.sh start"
    return 1
  fi
  printf '\n复位演示数据 …\n'
  if docker compose exec -T mysql mysql -uroot --default-character-set=utf8mb4 <"$sql"; then
    ok "演示数据已复位（回归产生的测试商品已下架）"
  else
    err "导入失败，用 ./scripts/dev.sh logs mysql 查看原因"
    return 1
  fi
  printf '\n'
}

do_clean() {
  ensure_docker || return 1
  confirm_wipe || return 1
  purge_volumes
  ok "已清空数据卷与本地 uploads/"
  printf '\n'
  dim "重新初始化：./scripts/dev.sh start（Flyway 自动建表 + 首次播种演示数据）"
  dim "一步到位：  ./scripts/dev.sh reset"
  printf '\n'
}

do_reset() {
  ensure_docker || return 1
  ensure_compose || return 1
  local force=0
  [ "${1:-}" = "-y" ] || [ "${1:-}" = "--yes" ] && force=1
  [ "$force" -eq 1 ] || confirm_wipe || return 1
  purge_volumes
  ok "旧数据卷已清空，开始重新初始化 …"
  do_start
}

case "${1:-start}" in
  start|up)        shift 2>/dev/null || true; do_start "$@" ;;
  stop)            shift 2>/dev/null || true; do_stop "$@" ;;
  down)            shift 2>/dev/null || true; do_down "$@" ;;
  restart)         shift 2>/dev/null || true; do_restart "$@" ;;
  rebuild)         shift 2>/dev/null || true; do_rebuild "$@" ;;
  status|ps)       do_status ;;
  logs|log)        shift 2>/dev/null || true; do_logs "$@" ;;
  clean)           do_clean ;;
  reset)           shift 2>/dev/null || true; do_reset "$@" ;;
  demo)            do_demo ;;
  *)
    printf '用法：%s [start|stop|down|restart|rebuild|status|logs|demo|clean|reset] [服务名…]\n' "$0"
    printf '服务名：mysql redis s3 app web app-ui\n'
    exit 1
    ;;
esac
