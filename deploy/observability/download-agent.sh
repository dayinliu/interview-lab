#!/usr/bin/env bash
# =====================================================================
# SkyWalking Java Agent 9.5.0 本地下载/校验脚本（08 §2，可复用）
# - 下载源：Apache 归档（archive.apache.org，版本锁定 9.5.0）
# - 校验：官方发布 sha512（本文件内置常量 + 远端 .sha512 双重比对）
# - 所有临时下载物落 D 盘仓库内 .cache/（deploy/observability/.cache，
#   已被 .gitignore 屏蔽；严禁放 C 盘）
# - 可选 --gateway：复制 agent 目录为 skywalking-agent-gateway，并按发行包
#   说明启用 Spring Cloud Gateway 4.x 所需可选插件（08 §2.3）。
#
# 用法（Git Bash / 任意 POSIX shell）：
#   ./download-agent.sh                 # 下载 + 校验 + 解压到 .cache/skywalking-agent
#   ./download-agent.sh --gateway      # 追加生成 .cache/skywalking-agent-gateway
# 校验值（官方 sha512，2026-12-27 取自
#   https://archive.apache.org/dist/skywalking/java-agent/9.5.0/....sha512）：
#   deb782b41e6cde1e4eae94f806bb73bccb0f6bd0362c6b9f90e387a6d84bad672c34b70ca204f9e5f74899726542c76c36b2e2af05ecbcab8fff73a661a3de21
# =====================================================================
set -euo pipefail

AGENT_VERSION="9.5.0"
BASE_URL="https://archive.apache.org/dist/skywalking/java-agent/${AGENT_VERSION}"
TGZ_NAME="apache-skywalking-java-agent-${AGENT_VERSION}.tgz"
EXPECTED_SHA512="deb782b41e6cde1e4eae94f806bb73bccb0f6bd0362c6b9f90e387a6d84bad672c34b70ca204f9e5f74899726542c76c36b2e2af05ecbcab8fff73a661a3de21"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CACHE_DIR="${SCRIPT_DIR}/.cache"
ENABLE_GATEWAY=0
[ "${1:-}" = "--gateway" ] && ENABLE_GATEWAY=1

mkdir -p "${CACHE_DIR}"

TGZ_PATH="${CACHE_DIR}/${TGZ_NAME}"

echo "[1/4] 下载 ${BASE_URL}/${TGZ_NAME} → ${TGZ_PATH}"
if [ ! -f "${TGZ_PATH}" ]; then
    curl -fL --retry 3 -o "${TGZ_PATH}" "${BASE_URL}/${TGZ_NAME}"
else
    echo "      已存在，跳过下载（删除文件可强制重下）"
fi

echo "[2/4] 校验 sha512（内置官方值 + 归档端 .sha512 双重比对）"
ACTUAL_SHA512="$(sha512sum "${TGZ_PATH}" | awk '{print $1}')"
if [ "${ACTUAL_SHA512}" != "${EXPECTED_SHA512}" ]; then
    echo "      FAIL: 实际 ${ACTUAL_SHA512}" >&2
    echo "            官方 ${EXPECTED_SHA512}" >&2
    exit 1
fi
REMOTE_SHA="$(curl -fsL "${BASE_URL}/${TGZ_NAME}.sha512" | awk '{print $1}')"
if [ "${ACTUAL_SHA512}" != "${REMOTE_SHA}" ]; then
    echo "      FAIL: 与归档端 .sha512 不一致（${REMOTE_SHA}）" >&2
    exit 1
fi
echo "      OK  sha512=${ACTUAL_SHA512}"

echo "[3/4] 解压到 ${CACHE_DIR}"
if [ ! -d "${CACHE_DIR}/skywalking-agent" ]; then
    tar -xzf "${TGZ_PATH}" -C "${CACHE_DIR}"
else
    echo "      已存在，跳过解压"
fi
ls -1 "${CACHE_DIR}/skywalking-agent" >/dev/null   # 产物自检

if [ "${ENABLE_GATEWAY}" = "1" ]; then
    echo "[4/4] 生成网关专用 Agent 目录（启用 Gateway 4.x 可选插件）"
    GW_DIR="${CACHE_DIR}/skywalking-agent-gateway"
    rm -rf "${GW_DIR}"
    cp -r "${CACHE_DIR}/skywalking-agent" "${GW_DIR}"
    # 可选插件 → plugins/（08 §2.3：仅启用 Gateway 4.x 所需集合；发行包布局为
    # optional-plugins/。Boot 3.2/Gateway 4.1 场景 = spring-cloud-gateway-4.x +
    # 其底座 webflux-6.x，其余版本插件留在 optional-plugins/ 保持惰性。
    # WebFlux 6 与 Reactor Netty 是否重复增强需运行期核查，见 agent.config.gateway 注释。）
    for pat in "apm-spring-cloud-gateway-4.x-plugin-*" "apm-spring-webflux-6.x-plugin-*"; do
        for jar in "${GW_DIR}"/optional-plugins/${pat}; do
            [ -e "${jar}" ] || { echo "      WARN: 未找到 ${pat}（发行包布局变更时人工核对）" >&2; continue; }
            mv "${jar}" "${GW_DIR}/plugins/"
            echo "      enabled: $(basename "${jar}")"
        done
    done
else
    echo "[4/4] 跳过网关目录（未传 --gateway）"
fi

echo "DONE: ${CACHE_DIR}/skywalking-agent"
