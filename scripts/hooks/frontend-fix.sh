#!/usr/bin/env bash
# lint-staged 调用：对暂存的前端文件做 prettier --write + eslint --fix
# 用法：frontend-fix.sh <项目目录名> <文件1> <文件2> ...
# 文件由 lint-staged 以「相对仓库根」的路径传入，这里切到项目目录并去掉前缀。
set -euo pipefail

PROJECT="$1"
shift

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
PROJ_DIR="$ROOT/$PROJECT"

# 将相对仓库根的路径转为相对项目目录的路径
files=()
for f in "$@"; do
  files+=("${f#"$PROJECT"/}")
done

cd "$PROJ_DIR"

# prettier 负责格式统一，eslint 负责代码质量修复；失败则阻断提交
./node_modules/.bin/prettier --write "${files[@]}"
./node_modules/.bin/eslint --fix "${files[@]}"
