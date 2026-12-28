#!/usr/bin/env python3
"""
本机离线 Agent Harness（零第三方依赖，基于本地 Ollama）
支持自由闲聊 + 多轮会话记忆 + 系统巡检（CPU/内存/磁盘/进程）+ 本地文件访问（列目录/读文件/搜文件/写文件）。

用法：
  1. 交互对话模式：python3 inspect_agent.py
  2. 指定模型对话：python3 inspect_agent.py -m qwen2.5:7b
  3. 单次命令执行：python3 inspect_agent.py -m qwen2.5:7b "列出当前目录文件并读一下 inspect_agent.py 前20行"

交互模式内置指令：
  /model <名>   切换模型（如 /model qwen2.5:7b 或 /model qwen3:4b）
  /tools        查看当前已注册工具列表
  /clear        清空当前多轮对话历史
  /quit         退出对话
"""

import argparse
import fnmatch
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

OLLAMA_BASE_URL = os.environ.get("OLLAMA_BASE_URL", "http://127.0.0.1:11434")
DEFAULT_MODEL = "qwen3:4b"
HOME_DIR = Path.home().resolve()
MAX_TOOL_OUTPUT_CHARS = 4000

SYSTEM_PROMPT = (
    "你是运行在用户本地 macOS 电脑上的智能助手与巡检 Agent。"
    "你可以与用户自然闲聊、回答各类知识与技术问题；"
    "当用户询问本机状态（CPU、内存、磁盘、进程）或要求查看、搜索、读取、保存本地文件时，"
    "请直接调用相应工具获取真实结果，禁止凭空编造系统指标或文件内容。"
    "普通闲聊或纯知识问答时不需要调用工具，直接回复即可。"
    "回答请简洁清晰。"
)


# ==================== 1. 路径安全解析辅助 ====================

def _resolve_local_path(raw_path: str, must_under_home_for_write: bool = False) -> Path:
    """展开 ~ 与相对路径；写入时仅允许落在用户家目录内且禁止敏感目录。"""
    p = Path(os.path.expanduser(raw_path or ".")).resolve()
    if must_under_home_for_write:
        if p != HOME_DIR and HOME_DIR not in p.parents:
            raise ValueError(f"安全拦截：仅允许写入用户目录 ({HOME_DIR}) 内的文件，拒绝写入 {p}")
        blocked_parts = {".ssh", ".gnupg", ".aws", ".kube"}
        if any(part in blocked_parts for part in p.parts):
            raise ValueError(f"安全拦截：禁止写入敏感配置目录 {p}")
    return p


# ==================== 2. 系统巡检工具（只读） ====================

def get_cpu_usage() -> dict:
    """读取本机 CPU 使用率与系统负载。"""
    top_out = subprocess.check_output(
        ["top", "-l", "1", "-n", "0"], text=True, stderr=subprocess.DEVNULL, timeout=10
    )
    cpu_line = next((line.strip() for line in top_out.splitlines() if "CPU usage:" in line), "")
    load_avg = subprocess.check_output(
        ["sysctl", "-n", "vm.loadavg"], text=True, stderr=subprocess.DEVNULL, timeout=5
    ).strip()
    cores = os.cpu_count() or 0
    return {
        "cpu_summary": cpu_line or "未解析到 CPU 行",
        "load_avg": load_avg,
        "logical_cores": cores,
    }


def get_disk_usage(path: str = "/") -> dict:
    """读取指定挂载点（默认 /）的磁盘占用率与剩余空间。"""
    if not re.match(r"^/[a-zA-Z0-9._/-]*$", path):
        raise ValueError(f"非法路径参数: {path}")
    usage = shutil.disk_usage(path)
    df_out = subprocess.check_output(
        ["df", "-h", path], text=True, stderr=subprocess.DEVNULL, timeout=5
    ).splitlines()
    gb = 1024 ** 3
    return {
        "path": path,
        "total_gb": round(usage.total / gb, 2),
        "used_gb": round(usage.used / gb, 2),
        "free_gb": round(usage.free / gb, 2),
        "used_percent": round(usage.used / usage.total * 100, 1) if usage.total else 0.0,
        "df_raw": df_out[-1] if len(df_out) >= 2 else "",
    }


def get_memory_usage() -> dict:
    """读取 macOS 统一内存总量与分页占用摘要。"""
    total_bytes = int(
        subprocess.check_output(["sysctl", "-n", "hw.memsize"], text=True, timeout=5).strip()
    )
    vm_out = subprocess.check_output(["vm_stat"], text=True, timeout=5)
    page_match = re.search(r"page size of (\d+) bytes", vm_out)
    page_size = int(page_match.group(1)) if page_match else 16384

    def pages(label: str) -> int:
        m = re.search(rf"{re.escape(label)}:\s+(\d+)\.", vm_out)
        return int(m.group(1)) if m else 0

    active = pages("Pages active") * page_size
    wired = pages("Pages wired down") * page_size
    compressed = pages("Pages occupied by compressor") * page_size
    free = (pages("Pages free") + pages("Pages speculative")) * page_size
    used_est = active + wired + compressed
    gb = 1024 ** 3
    return {
        "total_gb": round(total_bytes / gb, 2),
        "used_estimated_gb": round(used_est / gb, 2),
        "used_percent": round(used_est / total_bytes * 100, 1) if total_bytes else 0.0,
        "active_gb": round(active / gb, 2),
        "wired_gb": round(wired / gb, 2),
        "compressed_gb": round(compressed / gb, 2),
        "free_gb": round(free / gb, 2),
    }


def get_top_processes(limit: int = 5) -> dict:
    """读取当前 CPU 占用最高的前 N 个进程（limit 限制 1~10）。"""
    limit = max(1, min(int(limit), 10))
    ps_out = subprocess.check_output(
        ["ps", "-Ao", "pid,pcpu,pmem,comm", "-r"], text=True, timeout=5
    ).splitlines()
    rows = [line.strip() for line in ps_out[1 : limit + 1] if line.strip()]
    return {"top_cpu_processes": rows}


# ==================== 3. 本地文件访问工具 ====================

def list_directory(path: str = ".", show_hidden: bool = False, limit: int = 50) -> dict:
    """列出本地目录中的文件与子目录。"""
    target = _resolve_local_path(path)
    if not target.exists():
        raise FileNotFoundError(f"目录不存在: {target}")
    if not target.is_dir():
        raise NotADirectoryError(f"不是目录: {target}")
    limit = max(1, min(int(limit), 100))

    entries = []
    for item in sorted(target.iterdir(), key=lambda x: (not x.is_dir(), x.name.lower())):
        if not show_hidden and item.name.startswith("."):
            continue
        try:
            size = item.stat().st_size if item.is_file() else None
        except OSError:
            size = None
        entries.append(
            {
                "name": item.name,
                "type": "dir" if item.is_dir() else "file",
                "size_bytes": size,
            }
        )
        if len(entries) >= limit:
            break
    return {"directory": str(target), "count": len(entries), "entries": entries}


def read_file(path: str, start_line: int = 1, max_lines: int = 100) -> dict:
    """读取本地文本文件内容（支持按行号分段，自动裁剪防止超出模型上下文）。"""
    target = _resolve_local_path(path)
    if not target.exists():
        raise FileNotFoundError(f"文件不存在: {target}")
    if not target.is_file():
        raise IsADirectoryError(f"目标不是文件: {target}")

    start_line = max(1, int(start_line))
    max_lines = max(1, min(int(max_lines), 200))

    with target.open("r", encoding="utf-8", errors="replace") as f:
        lines = f.readlines()

    total_lines = len(lines)
    slice_lines = lines[start_line - 1 : start_line - 1 + max_lines]
    content = "".join(slice_lines)
    truncated = False
    if len(content) > MAX_TOOL_OUTPUT_CHARS:
        content = content[:MAX_TOOL_OUTPUT_CHARS] + "\n...[内容过长已截断]"
        truncated = True

    return {
        "path": str(target),
        "total_lines": total_lines,
        "start_line": start_line,
        "returned_lines": len(slice_lines),
        "truncated": truncated,
        "content": content,
    }


def search_files(directory: str = ".", name_pattern: str = "*", keyword: str = "", limit: int = 20) -> dict:
    """在本地目录递归搜索匹配文件名或包含指定文本关键词的文件。"""
    root = _resolve_local_path(directory)
    if not root.exists() or not root.is_dir():
        raise FileNotFoundError(f"搜索目录不存在: {root}")
    limit = max(1, min(int(limit), 50))
    skip_dirs = {".git", "node_modules", "target", "build", ".venv", "venv", "__pycache__"}

    matches = []
    for cur_dir, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in skip_dirs and not d.startswith(".")]
        for fname in filenames:
            if not fnmatch.fnmatch(fname, name_pattern or "*"):
                continue
            fpath = Path(cur_dir) / fname
            if not keyword:
                matches.append({"path": str(fpath)})
            else:
                try:
                    if fpath.stat().st_size > 2 * 1024 * 1024:
                        continue
                    with fpath.open("r", encoding="utf-8", errors="ignore") as f:
                        for lineno, line in enumerate(f, 1):
                            hit_idx = line.lower().find(keyword.lower())
                            if hit_idx >= 0:
                                start = max(0, hit_idx - 45)
                                end = min(len(line), hit_idx + len(keyword) + 95)
                                snippet = ("..." if start > 0 else "") + line[start:end].strip() + ("..." if end < len(line) else "")
                                matches.append(
                                    {
                                        "path": str(fpath),
                                        "line": lineno,
                                        "column": hit_idx + 1,
                                        "snippet": snippet,
                                    }
                                )
                                break
                except OSError:
                    continue
            if len(matches) >= limit:
                return {"directory": str(root), "count": len(matches), "matches": matches}

    return {"directory": str(root), "count": len(matches), "matches": matches}


def write_file(path: str, content: str, append: bool = False) -> dict:
    """在用户家目录内写入或追加本地文本文件（如保存巡检报告/笔记）。"""
    target = _resolve_local_path(path, must_under_home_for_write=True)
    target.parent.mkdir(parents=True, exist_ok=True)
    mode = "a" if append else "w"
    with target.open(mode, encoding="utf-8") as f:
        f.write(content)
    return {
        "path": str(target),
        "mode": "append" if append else "overwrite",
        "written_chars": len(content),
    }


# ==================== 4. 工具白名单与 Schema 定义 ====================

ALLOWED_TOOLS = {
    "get_cpu_usage": get_cpu_usage,
    "get_disk_usage": get_disk_usage,
    "get_memory_usage": get_memory_usage,
    "get_top_processes": get_top_processes,
    "list_directory": list_directory,
    "read_file": read_file,
    "search_files": search_files,
    "write_file": write_file,
}

TOOL_SCHEMAS = [
    {
        "type": "function",
        "function": {
            "name": "get_cpu_usage",
            "description": "获取本机当前 CPU 使用率（user/sys/idle）、系统负载与核心数",
            "parameters": {"type": "object", "properties": {}},
        },
    },
    {
        "type": "function",
        "function": {
            "name": "get_disk_usage",
            "description": "获取本机磁盘总容量、已用、剩余空间与占用率",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "挂载路径，默认为 /"},
                },
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "get_memory_usage",
            "description": "获取本机统一内存总量、已用估算与占比",
            "parameters": {"type": "object", "properties": {}},
        },
    },
    {
        "type": "function",
        "function": {
            "name": "get_top_processes",
            "description": "获取本机当前 CPU 占用最高的前 N 个进程列表",
            "parameters": {
                "type": "object",
                "properties": {
                    "limit": {"type": "integer", "description": "返回进程数量，范围 1~10，默认 5"},
                },
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "list_directory",
            "description": "列出本地指定目录中的文件与子目录（支持 ~ 与相对路径，默认当前目录 .）",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "目录路径，例如 . 或 ~/Desktop"},
                    "show_hidden": {"type": "boolean", "description": "是否显示隐藏文件，默认 false"},
                    "limit": {"type": "integer", "description": "最多返回条目数，默认 50"},
                },
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "read_file",
            "description": "读取本地文本文件的内容（支持 ~ 与相对路径，可指定起始行号和最大行数）",
            "parameters": {
                "type": "object",
                "required": ["path"],
                "properties": {
                    "path": {"type": "string", "description": "本地文件路径"},
                    "start_line": {"type": "integer", "description": "起始行号，默认 1"},
                    "max_lines": {"type": "integer", "description": "最多读取行数，默认 100"},
                },
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "search_files",
            "description": "在指定目录递归搜索匹配文件名模式或包含关键词的本地文件",
            "parameters": {
                "type": "object",
                "properties": {
                    "directory": {"type": "string", "description": "起始搜索目录，默认当前目录 ."},
                    "name_pattern": {"type": "string", "description": "文件名通配符，如 *.log、*.py，默认 *"},
                    "keyword": {"type": "string", "description": "文件内容关键词（留空则仅按文件名搜索）"},
                    "limit": {"type": "integer", "description": "最多返回结果数，默认 20"},
                },
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "write_file",
            "description": "将文本内容写入或追加到用户家目录内的本地文件（如保存巡检报告或笔记）",
            "parameters": {
                "type": "object",
                "required": ["path", "content"],
                "properties": {
                    "path": {"type": "string", "description": "目标文件路径（需位于用户家目录内）"},
                    "content": {"type": "string", "description": "要写入的文本内容"},
                    "append": {"type": "boolean", "description": "true 为追加，false 为覆盖，默认 false"},
                },
            },
        },
    },
]


# ==================== 5. 调用本地 Ollama（绕过系统代理） ====================

NO_PROXY_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def strip_thinking(text: str) -> str:
    """清洗 qwen3 / deepseek-r1 的思考标签（兼容成对标签和模板预填仅含 </think> 两种情况）。"""
    text = re.sub(r"<think>.*?</think>", "", text, flags=re.S)
    if "</think>" in text:
        text = text.split("</think>", 1)[1]
    return text.strip()


def call_ollama_chat_stream(model: str, messages: list, show_think: bool = False) -> dict:
    """流式调用本地 Ollama /api/chat（支持 tools，扩大上下文至 8192，绕过系统代理）。"""
    is_thinking_model = "qwen3" in model or "r1" in model
    send_messages = messages
    if "qwen3" in model and not show_think:
        send_messages = [dict(m) for m in messages]
        for m in reversed(send_messages):
            if m.get("role") == "user":
                m["content"] = str(m.get("content") or "") + " /no_think"
                break

    payload = {
        "model": model,
        "messages": send_messages,
        "tools": TOOL_SCHEMAS,
        "stream": True,
        "options": {
            "temperature": 0.3,
            "num_ctx": 8192,
            "num_predict": 1024 if is_thinking_model else 800,
        },
    }
    if is_thinking_model and not show_think:
        payload["think"] = False

    req = urllib.request.Request(
        f"{OLLAMA_BASE_URL}/api/chat",
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    full_content = []
    full_thinking = []
    tool_calls = []
    dot_counter = 0

    try:
        with NO_PROXY_OPENER.open(req, timeout=180) as resp:
            for raw_line in resp:
                line = raw_line.decode("utf-8", errors="ignore").strip()
                if not line:
                    continue
                chunk = json.loads(line)
                msg = chunk.get("message") or {}

                t_piece = msg.get("thinking") or ""
                if t_piece:
                    full_thinking.append(t_piece)
                    if show_think:
                        print(t_piece, end="", file=sys.stderr, flush=True)
                    else:
                        dot_counter += len(t_piece)
                        if dot_counter >= 40:
                            print(".", end="", file=sys.stderr, flush=True)
                            dot_counter = 0

                piece = msg.get("content") or ""
                if piece:
                    full_content.append(piece)
                    if is_thinking_model and not full_thinking:
                        dot_counter += len(piece)
                        if dot_counter >= 40:
                            print(".", end="", file=sys.stderr, flush=True)
                            dot_counter = 0

                if msg.get("tool_calls"):
                    tool_calls.extend(msg["tool_calls"])
                if chunk.get("done"):
                    break
    except urllib.error.URLError as e:
        raise RuntimeError(
            f"无法连接本地 Ollama ({OLLAMA_BASE_URL})，请确认已运行 `ollama serve`：{e}"
        ) from e

    print("", file=sys.stderr, flush=True)

    return {
        "message": {
            "role": "assistant",
            "content": "".join(full_content),
            "tool_calls": tool_calls,
        }
    }


# ==================== 6. 受限 ReAct 执行循环（支持多轮会话记忆） ====================

def run_turn(messages: list, user_query: str, model: str, max_steps: int = 6, think: bool = False) -> str:
    messages.append({"role": "user", "content": user_query})

    # 控制历史长度，避免多轮闲聊后撑爆小模型上下文
    if len(messages) > 25:
        messages[:] = [messages[0]] + messages[-24:]

    for step in range(1, max_steps + 1):
        print(f"[Step {step}] 请求模型 {model} ", end="", file=sys.stderr, flush=True)
        t0 = time.time()
        resp = call_ollama_chat_stream(model=model, messages=messages, show_think=think)
        elapsed = time.time() - t0
        msg = resp.get("message", {})
        tool_calls = msg.get("tool_calls") or []

        assistant_entry = {
            "role": "assistant",
            "content": strip_thinking(msg.get("content") or ""),
        }
        if tool_calls:
            assistant_entry["tool_calls"] = tool_calls
        messages.append(assistant_entry)

        if not tool_calls:
            clean = strip_thinking(msg.get("content") or "")
            print(f"[Step {step}] 完成（耗时 {elapsed:.2f}s）", file=sys.stderr, flush=True)
            return clean or (msg.get("content") or "").strip()

        print(
            f"[Step {step}] 模型调用 {len(tool_calls)} 个工具（耗时 {elapsed:.2f}s）",
            file=sys.stderr,
            flush=True,
        )

        for tc in tool_calls:
            fn = tc.get("function", {})
            tool_name = fn.get("name", "")
            raw_args = fn.get("arguments") or {}
            if isinstance(raw_args, str):
                try:
                    args = json.loads(raw_args) if raw_args.strip() else {}
                except json.JSONDecodeError:
                    args = {}
            else:
                args = raw_args

            if tool_name not in ALLOWED_TOOLS:
                observation = {"error": f"安全拦截：工具 `{tool_name}` 不在注册清单中"}
                print(f"  ✖ [白名单拦截] {tool_name}({args})", file=sys.stderr, flush=True)
            else:
                try:
                    result = ALLOWED_TOOLS[tool_name](**args)
                    observation = {"ok": True, "data": result}
                    preview = json.dumps(result, ensure_ascii=False)
                    if len(preview) > 260:
                        preview = preview[:260] + "..."
                    print(f"  ✓ [执行工具] {tool_name}({args}) -> {preview}", file=sys.stderr, flush=True)
                except Exception as e:
                    observation = {"ok": False, "error": str(e)}
                    print(f"  ! [工具异常] {tool_name}({args}) -> {e}", file=sys.stderr, flush=True)

            messages.append(
                {
                    "role": "tool",
                    "tool_name": tool_name,
                    "content": json.dumps(observation, ensure_ascii=False),
                }
            )

    return f"执行中止：已达到最大推理步数上限（max_steps={max_steps}）。"


def main():
    parser = argparse.ArgumentParser(description="本机 Ollama 自由对话 + 系统巡检 + 本地文件 Agent")
    parser.add_argument("query", nargs="*", help="单次指令；不传则进入多轮交互对话模式")
    parser.add_argument("-m", "--model", default=DEFAULT_MODEL, help=f"Ollama 模型名（默认 {DEFAULT_MODEL}）")
    parser.add_argument("--max-steps", type=int, default=6, help="单轮 ReAct 最大步数（默认 6）")
    parser.add_argument("--think", action="store_true", help="显示思考型模型推理过程")
    args = parser.parse_args()

    messages = [{"role": "system", "content": SYSTEM_PROMPT}]
    current_model = args.model

    if args.query:
        q = " ".join(args.query)
        answer = run_turn(messages, q, model=current_model, max_steps=args.max_steps, think=args.think)
        print("\n=== 回复 ===")
        print(answer)
        return

    print(f"已启动本机 Agent（模型: {current_model} | 当前目录: {os.getcwd()}）")
    print(f"可用工具: {', '.join(ALLOWED_TOOLS.keys())}")
    print("支持自由闲聊、系统巡检与本地文件操作；内置命令: /model <模型名> | /tools | /clear | /quit\n")

    while True:
        try:
            q = input("Agent> ").strip()
        except (EOFError, KeyboardInterrupt):
            print("\n已退出。")
            break
        if not q:
            continue
        if q in {"/quit", "/exit", "/bye"}:
            break
        if q == "/clear":
            messages = [{"role": "system", "content": SYSTEM_PROMPT}]
            print("已清空多轮对话历史。\n")
            continue
        if q == "/tools":
            print("已注册工具：", ", ".join(ALLOWED_TOOLS.keys()), "\n")
            continue
        if q.startswith("/model"):
            parts = q.split(maxsplit=1)
            if len(parts) == 2 and parts[1].strip():
                current_model = parts[1].strip()
                print(f"已切换模型为: {current_model}\n")
            else:
                print(f"当前模型: {current_model}（用法: /model qwen2.5:7b）\n")
            continue

        try:
            answer = run_turn(messages, q, model=current_model, max_steps=args.max_steps, think=args.think)
            print("\n" + answer + "\n")
        except Exception as e:
            print(f"\n[错误] {e}\n", file=sys.stderr)


if __name__ == "__main__":
    main()
