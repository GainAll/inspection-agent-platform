#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
export JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:/opt/homebrew/bin:$PATH"

echo "1/4 确保 MySQL 已启动..."
brew services start mysql >/dev/null 2>&1 || true
mysql -u root -e "CREATE DATABASE IF NOT EXISTS inspection_agent DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

echo "2/4 检查本地 Ollama 服务 (http://127.0.0.1:11434)..."
if [ -x /opt/homebrew/bin/ollama ]; then
  if ! (nc -z 127.0.0.1 11434 >/dev/null 2>&1 || /usr/sbin/lsof -iTCP:11434 -sTCP:LISTEN -nP >/dev/null 2>&1); then
    echo "    启动 ollama serve（后台）..."
    nohup /opt/homebrew/bin/ollama serve > "$ROOT_DIR/ollama.log" 2>&1 &
    echo $! > "$ROOT_DIR/.ollama.pid"
  else
    echo "    Ollama 已在 11434 端口运行，跳过启动。"
  fi
else
  echo "    未检测到 /opt/homebrew/bin/ollama，跳过启动。"
fi

echo "3/4 启动 Spring Boot 后端 (http://127.0.0.1:8080)..."
cd "$ROOT_DIR/backend"
if [ ! -f target/inspection-agent-0.1.0-SNAPSHOT.jar ]; then
  mvn -s maven-settings.xml -q clean package -DskipTests
fi
nohup java -jar target/inspection-agent-0.1.0-SNAPSHOT.jar > "$ROOT_DIR/backend.log" 2>&1 &
echo $! > "$ROOT_DIR/.backend.pid"

echo "4/4 启动 Vue 3 前端 (http://127.0.0.1:5173)..."
cd "$ROOT_DIR/frontend"
nohup npm run dev > "$ROOT_DIR/frontend.log" 2>&1 &
echo $! > "$ROOT_DIR/.frontend.pid"

echo "✅ 启动完成！"
echo "   前端中控台：http://127.0.0.1:5173"
echo "   后端接口：  http://127.0.0.1:8080"
echo "   停止服务：  kill \$(cat .backend.pid .frontend.pid)"
