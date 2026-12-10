#!/usr/bin/env bash
# 易宸商城 · 本地开发一键启停脚本
#
# 用法：
#   ./scripts/dev.sh            # 启动 MySQL/Redis + 后端 + 管理后台 + 买家前台
#   ./scripts/dev.sh start      # 同上
#   ./scripts/dev.sh stop       # 全部关闭（保留数据库容器数据）
#   ./scripts/dev.sh restart
#   ./scripts/dev.sh status     # 查看各服务状态
#   ./scripts/dev.sh logs [api|admin|app]   # 跟随日志
#
# 端口：后端 8081 / 管理后台 5174 / 买家前台 5175 / MySQL 3306 / Redis 6380
#
# 说明：MySQL 与 Redis 用的是本地容器 yichen-mall-mysql / yichen-mall-redis
#       （端口 3306 / 6380，与 application.yml 一致）。若尚未创建：
#   docker run -d --name yichen-mall-mysql -p 127.0.0.1:3306:3306 \
#     -e MYSQL_ALLOW_EMPTY_PASSWORD=yes -e MYSQL_DATABASE=yichen_mall mysql:8.4
#   docker run -d --name yichen-mall-redis -p 127.0.0.1:6380:6379 redis:7-alpine
# 图片上传：脚本自动拉起 S3 兼容对象存储（默认 RustFS 容器 yichen-mall-rustfs，
# 9000 / 控制台 9001）并注入 STORAGE_* 环境变量；存储不可用时后端回落本地磁盘 uploads/。
# 可用 S3_IMAGE / S3_COMMAND 覆盖镜像与启动命令（切 MinIO 见 docker-compose.yml 注释）。

set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUN_DIR="$ROOT/.dev"
LOG_DIR="$RUN_DIR/logs"
mkdir -p "$LOG_DIR"

API_PORT=8081
ADMIN_PORT=5174
APP_PORT=5175
# 本地开发依赖（与 application.yml 中的 datasource / redis 保持一致）
MYSQL_PORT=3306
REDIS_PORT=6380
# S3 兼容对象存储（图片上传）；未启动时后端回落本地磁盘
# 默认 RustFS；S3_IMAGE / S3_COMMAND 可由环境变量覆盖以切回 MinIO
S3_PORT=9000
S3_CONTAINER_RUSTFS=yichen-mall-rustfs
S3_CONTAINER_MINIO=yichen-mall-minio
S3_IMAGE=${S3_IMAGE:-rustfs/rustfs:latest}
S3_COMMAND=${S3_COMMAND:-rustfs}
S3_USER=yichen
S3_PASSWORD=mallminio2026
S3_BUCKET=yichen-mall

API_PID="$RUN_DIR/api.pid"
ADMIN_PID="$RUN_DIR/admin.pid"
APP_PID="$RUN_DIR/app.pid"

API_LOG="$LOG_DIR/api.log"
ADMIN_LOG="$LOG_DIR/admin.log"
APP_LOG="$LOG_DIR/app.log"

C_OK=$'\033[32m'; C_WARN=$'\033[33m'; C_ERR=$'\033[31m'; C_DIM=$'\033[2m'; C_END=$'\033[0m'
ok()   { printf '%s✔%s %s\n' "$C_OK" "$C_END" "$1"; }
warn() { printf '%s!%s %s\n' "$C_WARN" "$C_END" "$1"; }
err()  { printf '%s✘%s %s\n' "$C_ERR" "$C_END" "$1"; }
dim()  { printf '%s%s%s\n' "$C_DIM" "$1" "$C_END"; }

port_busy() { lsof -nP -iTCP:"$1" -sTCP:LISTEN -t >/dev/null 2>&1; }
port_pid()  { lsof -nP -iTCP:"$1" -sTCP:LISTEN -t 2>/dev/null | head -1; }

wait_http() { # $1=url  $2=秒数
  local url=$1 limit=${2:-60} i=0
  while [ "$i" -lt "$limit" ]; do
    if curl -fsS -m 2 -o /dev/null "$url" 2>/dev/null; then return 0; fi
    # 后端 /api/ping 需要业务码判断；只要 TCP 通且返回 JSON 也算就绪
    if curl -sS -m 2 -o /dev/null "$url" 2>/dev/null; then return 0; fi
    i=$((i+1)); sleep 1
  done
  return 1
}

ensure_node_modules() { # $1=目录
  if [ ! -d "$1/node_modules" ]; then
    warn "$(basename "$1") 缺少依赖，执行 npm install …"
    ( cd "$1" && npm install --no-fund --no-audit ) || { err "npm install 失败"; return 1; }
  fi
}

start_infra() {
  # 本地开发用的是 3306/6380 这套容器（与 application.yml 一致）；
  # docker-compose.yml 里的 13306/16380 是给容器化部署用的，不要在这里 up，
  # 否则会额外拉起一套空库容器，和后端实际连接的库对不上。
  if port_busy "$MYSQL_PORT" && port_busy "$REDIS_PORT"; then
    ok "MySQL($MYSQL_PORT) / Redis($REDIS_PORT) 已在运行"
    return 0
  fi

  if ! command -v docker >/dev/null 2>&1 || ! docker info >/dev/null 2>&1; then
    warn "Docker 未运行，且 MySQL/Redis 未就绪，后端很可能启动失败"
    dim "  请先启动 Docker Desktop，或手动起容器（见 scripts/dev.sh 顶部注释）"
    return 0
  fi

  dim "尝试启动已有容器 yichen-mall-mysql / yichen-mall-redis …"
  docker start yichen-mall-mysql yichen-mall-redis >/dev/null 2>&1 || true

  local i=0
  while [ "$i" -lt 45 ]; do
    if port_busy "$MYSQL_PORT" && port_busy "$REDIS_PORT"; then break; fi
    i=$((i+1)); sleep 1
  done

  if port_busy "$MYSQL_PORT" && port_busy "$REDIS_PORT"; then
    ok "MySQL($MYSQL_PORT) / Redis($REDIS_PORT) 已就绪"
  else
    warn "容器不存在或启动失败，可用以下命令创建本地依赖："
    dim "  docker run -d --name yichen-mall-mysql -p 127.0.0.1:3306:3306 -e MYSQL_ALLOW_EMPTY_PASSWORD=yes -e MYSQL_DATABASE=yichen_mall mysql:8.4"
    dim "  docker run -d --name yichen-mall-redis -p 127.0.0.1:6380:6379 redis:7-alpine"
  fi
}

start_s3() {
  # 图片上传用 S3 兼容对象存储；容器不可用时后端回落本地磁盘，不阻塞开发。
  if port_busy "$S3_PORT"; then
    ok "S3 对象存储($S3_PORT) 已在运行"
    return 0
  fi
  if ! command -v docker >/dev/null 2>&1 || ! docker info >/dev/null 2>&1; then
    warn "Docker 未运行，图片上传将落本地磁盘 uploads/"
    return 0
  fi

  # 优先复用已存在的容器（含停掉的实例），否则按 S3_IMAGE 新建
  local container=""
  for c in "$S3_CONTAINER_RUSTFS" "$S3_CONTAINER_MINIO"; do
    if docker ps -a --format '{{.Names}}' 2>/dev/null | grep -qx "$c"; then
      container="$c"; break
    fi
  done
  if [ -n "$container" ]; then
    dim "启动已有对象存储容器 $container …"
    docker start "$container" >/dev/null 2>&1 || true
  else
    dim "启动对象存储容器 $S3_CONTAINER_RUSTFS （$S3_IMAGE）…"
    local -a cmd=()
    read -ra cmd <<< "$S3_COMMAND"
    docker run -d --name "$S3_CONTAINER_RUSTFS" \
      -p 127.0.0.1:"$S3_PORT":9000 -p 127.0.0.1:9001:9001 \
      -e RUSTFS_ACCESS_KEY="$S3_USER" -e RUSTFS_SECRET_KEY="$S3_PASSWORD" -e RUSTFS_VOLUMES=/data \
      -e MINIO_ROOT_USER="$S3_USER" -e MINIO_ROOT_PASSWORD="$S3_PASSWORD" \
      -v rustfs-data:/data \
      "$S3_IMAGE" "${cmd[@]}" >/dev/null 2>&1 || true
  fi

  local i=0
  while [ "$i" -lt 30 ]; do
    port_busy "$S3_PORT" && break
    i=$((i+1)); sleep 1
  done

  if port_busy "$S3_PORT"; then
    ok "S3 对象存储已就绪 http://localhost:$S3_PORT （控制台 9001）"
  else
    warn "对象存储未启动，图片上传将落本地磁盘 uploads/"
    dim "  手动启动：docker run -d --name $S3_CONTAINER_RUSTFS -p 127.0.0.1:$S3_PORT:9000 -p 127.0.0.1:9001:9001 $S3_IMAGE"
  fi
}

start_api() {
  if port_busy "$API_PORT"; then
    warn "端口 $API_PORT 已被占用 (pid $(port_pid "$API_PORT"))，跳过后端启动"
    return 0
  fi
  local jar
  jar=$(ls -1 "$ROOT"/yichen-mall-server/target/yichen-mall-server-*.jar 2>/dev/null | grep -v 'sources\|javadoc\|original' | head -1)
  if [ -z "$jar" ]; then
    warn "未找到后端 jar，执行 mvn package（首次较慢）…"
    ( cd "$ROOT" && mvn -q -DskipTests package ) || { err "Maven 打包失败"; return 1; }
    jar=$(ls -1 "$ROOT"/yichen-mall-server/target/yichen-mall-server-*.jar 2>/dev/null | grep -v 'sources\|javadoc\|original' | head -1)
  fi
  [ -z "$jar" ] && { err "仍未找到 jar"; return 1; }

  # S3 对象存储就绪则走后端对象存储，否则用本地磁盘（application.yml 默认 local）
  local storage_env=""
  if port_busy "$S3_PORT"; then
    storage_env="STORAGE_TYPE=minio STORAGE_ENDPOINT=http://127.0.0.1:$S3_PORT STORAGE_PUBLIC_URL=http://127.0.0.1:$S3_PORT STORAGE_ACCESS_KEY=$S3_USER STORAGE_SECRET_KEY=$S3_PASSWORD STORAGE_BUCKET=$S3_BUCKET"
    dim "图片存储：S3 兼容对象存储 http://127.0.0.1:$S3_PORT/$S3_BUCKET"
  else
    dim "图片存储：本地磁盘 uploads/"
  fi

  dim "启动后端 $(basename "$jar") …"
  ( cd "$ROOT" && env $storage_env nohup java -jar "$jar" >"$API_LOG" 2>&1 & echo $! >"$API_PID" )
  if wait_http "http://localhost:$API_PORT/api/ping" 90; then
    ok "后端已就绪 http://localhost:$API_PORT"
  else
    err "后端启动超时，请查看 $API_LOG"
    return 1
  fi
}

start_ui() { # $1=名称 $2=目录 $3=端口 $4=日志 $5=pid文件
  local name=$1 dir=$2 port=$3 log=$4 pidf=$5
  if port_busy "$port"; then
    warn "$name 端口 $port 已被占用 (pid $(port_pid "$port"))，跳过"
    return 0
  fi
  ensure_node_modules "$dir" || return 1
  dim "启动 $name …"
  ( cd "$dir" && nohup npm run dev >"$log" 2>&1 & echo $! >"$pidf" )
  if wait_http "http://localhost:$port/" 60; then
    ok "$name 已就绪 http://localhost:$port"
  else
    err "$name 启动超时，请查看 $log"
    return 1
  fi
}

do_start() {
  printf '\n%s易宸商城 · 本地开发环境%s\n\n' "$C_DIM" "$C_END"
  start_infra
  start_s3
  start_api || true
  start_ui "管理后台" "$ROOT/yichen-mall-admin-ui" "$ADMIN_PORT" "$ADMIN_LOG" "$ADMIN_PID" || true
  start_ui "买家前台" "$ROOT/yichen-mall-app-ui"   "$APP_PORT"   "$APP_LOG"   "$APP_PID"   || true
  printf '\n'
  ok "买家前台  http://localhost:$APP_PORT"
  ok "管理后台  http://localhost:$ADMIN_PORT   (admin / yichen123)"
  ok "API 探活  http://localhost:$API_PORT/api/ping"
  printf '\n'
  dim "日志目录：$LOG_DIR"
  dim "关闭服务：./scripts/dev.sh stop"
  printf '\n'
}

kill_pidfile() { # $1=pid文件 $2=名称
  local pidf=$1 name=$2 pid
  [ -f "$pidf" ] || return 0
  pid=$(cat "$pidf" 2>/dev/null || true)
  if [ -n "${pid:-}" ] && kill -0 "$pid" 2>/dev/null; then
    pkill -TERM -P "$pid" 2>/dev/null || true
    kill -TERM "$pid" 2>/dev/null || true
    for _ in 1 2 3 4 5 6 7 8 9 10; do
      kill -0 "$pid" 2>/dev/null || break
      sleep 0.3
    done
    kill -KILL "$pid" 2>/dev/null || true
    ok "$name 已关闭"
  fi
  rm -f "$pidf"
}

do_stop() {
  printf '\n关闭易宸商城本地服务 …\n'
  kill_pidfile "$API_PID" "后端"
  kill_pidfile "$ADMIN_PID" "管理后台"
  kill_pidfile "$APP_PID" "买家前台"
  # 兜底：按端口清理残留（子进程如 vite / java 可能脱离父进程）
  for spec in "$API_PORT:后端" "$ADMIN_PORT:管理后台" "$APP_PORT:买家前台"; do
    p=${spec%%:*}; n=${spec#*:}
    if port_busy "$p"; then
      port_pid "$p" | xargs -r kill -TERM 2>/dev/null || true
      sleep 0.5
      port_busy "$p" && port_pid "$p" | xargs -r kill -KILL 2>/dev/null || true
      ok "$n 释放端口 $p"
    fi
  done
  printf '\n'
  dim "MySQL / Redis 容器仍在运行（数据保留）。彻底停止：docker stop yichen-mall-mysql yichen-mall-redis"
  printf '\n'
}

do_status() {
  printf '\n'
  for spec in "后端:$API_PORT" "管理后台:$ADMIN_PORT" "买家前台:$APP_PORT"; do
    n=${spec%%:*}; p=${spec#*:}
    if port_busy "$p"; then
      printf '%s✔%s %-8s %s:%s  (pid %s)\n' "$C_OK" "$C_END" "$n" "http://localhost" "$p" "$(port_pid "$p")"
    else
      printf '%s✘%s %-8s 未运行\n' "$C_ERR" "$C_END" "$n"
    fi
  done
  printf '\n'
  if port_busy "$MYSQL_PORT"; then
    printf '%s✔%s %-8s 127.0.0.1:%s\n' "$C_OK" "$C_END" "MySQL" "$MYSQL_PORT"
  else
    printf '%s✘%s %-8s 未运行\n' "$C_ERR" "$C_END" "MySQL"
  fi
  if port_busy "$REDIS_PORT"; then
    printf '%s✔%s %-8s 127.0.0.1:%s\n' "$C_OK" "$C_END" "Redis" "$REDIS_PORT"
  else
    printf '%s✘%s %-8s 未运行\n' "$C_ERR" "$C_END" "Redis"
  fi
  if port_busy "$S3_PORT"; then
    printf '%s✔%s %-8s 127.0.0.1:%s （图片对象存储，RustFS/MinIO）\n' "$C_OK" "$C_END" "对象存储" "$S3_PORT"
  else
    printf '%s-%s %-8s 未运行（图片落本地磁盘）\n' "$C_DIM" "$C_END" "对象存储"
  fi
  printf '\n'
}

do_logs() {
  case "${1:-api}" in
    api|backend|后端) tail -f "$API_LOG" ;;
    admin|后台)       tail -f "$ADMIN_LOG" ;;
    app|h5|前台)      tail -f "$APP_LOG" ;;
    *) err "未知日志：$1（可选 api / admin / app）" ;;
  esac
}

case "${1:-start}" in
  start)            do_start ;;
  stop)             do_stop ;;
  restart)          do_stop; sleep 1; do_start ;;
  status)           do_status ;;
  logs)             shift; do_logs "${1:-api}" ;;
  *) printf '用法：%s [start|stop|restart|status|logs api|admin|app]\n' "$0" ;;
esac
