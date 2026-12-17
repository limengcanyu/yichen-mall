#!/bin/sh
# 以 root 启动时：修正 uploads 卷属主后降权到 mall（uid 10001）运行
# 命名卷默认 root:root，local 存储需要写的目录在这里一次性交给业务用户
set -e

if [ "$(id -u)" = "0" ]; then
  if [ -d /app/uploads ]; then
    chown -R mall:mall /app/uploads 2>/dev/null || true
  fi
  exec gosu mall "$@"
fi

exec "$@"
