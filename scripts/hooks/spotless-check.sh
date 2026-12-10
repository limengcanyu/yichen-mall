#!/usr/bin/env bash
# lint-staged 调用：对暂存的 Java 文件做 Spotless 格式化。
# Spotless 的 check goal 是全量Maven目标，无法只查单文件；这里用 apply 自动修正
# 暂存文件的空白/换行问题，再由 lint-staged 把修正结果重新暂存。
# 完整的 Checkstyle 静态检查在 mvn verify / CI 阶段执行。
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
cd "$ROOT"

mvn -q spotless:apply
