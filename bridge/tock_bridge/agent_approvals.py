"""
agent_approvals.py – AI coding agent permission requests & hook manager for Tock Bridge.

Modeled directly after PhoneBox's ApprovalStore / ClaudeHook / CodexHook / CursorHook:
  - Local-only HTTP hooks (/api/hooks/claude/permission, /api/hooks/codex/permission,
    /api/hooks/cursor/permission) wait cleanly for the phone's Allow / Deny decision.
  - When no phone is actively watching or timeout elapses, hooks return empty output
    so Claude Code / Codex / Cursor fall back to their normal terminal prompt seamlessly.
  - Fail-closed high-risk classification marks write/shell/MCP actions as high_risk.
  - Non-destructive JSON merger installs/removes hooks in ~/.claude/settings.json,
    ~/.codex/hooks.json, and ~/.cursor/hooks.json without disturbing user hooks.
"""

from __future__ import annotations

import json
import os
import secrets
import threading
import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import Optional

_LOW_RISK_TOOLS = frozenset({
    "Read",
    "Glob",
    "Grep",
    "LS",
    "WebFetch",
    "WebSearch",
    "TodoWrite",
    "AskUserQuestion",
})

CLAUDE_ENDPOINT = "/api/hooks/claude/permission"
CLAUDE_CONTINUED_ENDPOINT = "/api/hooks/claude/continued"
CODEX_ENDPOINT = "/api/hooks/codex/permission"
CURSOR_ENDPOINT = "/api/hooks/cursor/permission"

DEFAULT_TIMEOUT_SEC = 120


def now_ms() -> int:
    return int(time.time() * 1000)


def is_high_risk(tool_name: str) -> bool:
    """Fail-closed whitelist matching PhoneBox: anything beyond known read-only tools is high risk."""
    return tool_name not in _LOW_RISK_TOOLS


def format_tool_title(tool: str) -> str:
    if tool == "Bash":
        return "Run a command"
    if tool in ("Edit", "MultiEdit"):
        return "Edit a file"
    if tool == "Write":
        return "Write a file"
    if tool == "NotebookEdit":
        return "Edit a notebook"
    if tool == "WebFetch":
        return "Fetch a web page"
    if tool == "WebSearch":
        return "Search the web"
    if tool == "Read":
        return "Read a file"
    if tool == "AskUserQuestion":
        return "Agent has a question"
    if tool.startswith("mcp__"):
        return "Use " + tool[5:].replace("__", " › ")
    return f"Use {tool}"


def _head_lines(text: str, max_lines: int = 12) -> str:
    lines = text.splitlines()
    if len(lines) <= max_lines:
        return text
    return "\n".join(lines[:max_lines]) + f"\n… ({len(lines) - max_lines} more lines)"


def format_tool_detail(tool: str, ti: dict) -> str:
    if not isinstance(ti, dict):
        return ""
    file_path = ti.get("file_path") or ti.get("notebook_path") or ti.get("path")
    detail: Optional[str] = None
    if tool == "Bash":
        detail = ti.get("command")
    elif tool in ("Edit", "MultiEdit", "Read", "NotebookEdit"):
        detail = file_path
    elif tool == "Write" and file_path:
        detail = f"{file_path}\n\n{_head_lines(str(ti.get('content') or ''), 12)}"
    elif tool == "WebFetch":
        detail = ti.get("url")
    elif tool == "WebSearch":
        detail = ti.get("query")

    if tool in ("Edit", "MultiEdit") and detail:
        added_parts: list[str] = []
        for k in ("new_string", "newText"):
            if isinstance(ti.get(k), str) and ti[k]:
                added_parts.append(ti[k])
        edits = ti.get("edits")
        if isinstance(edits, list):
            for ed in edits:
                if isinstance(ed, dict):
                    for k in ("newText", "new_string"):
                        if isinstance(ed.get(k), str) and ed[k]:
                            added_parts.append(ed[k])
        if added_parts:
            detail = f"{detail}\n\n{_head_lines(chr(10).join(added_parts), 12)}"

    if detail is None:
        try:
            detail = json.dumps(ti, indent=2)
        except Exception:
            detail = str(ti)

    s = str(detail)
    return (s[:3000] + "…") if len(s) > 3000 else s


def project_name_from_cwd(cwd: str) -> str:
    cleaned = cwd.strip().rstrip("\\/")
    if not cleaned:
        return "Workspace"
    return os.path.basename(cleaned) or cleaned


@dataclass
class ApprovalCard:
    id: str
    source: str
    session: str
    project: str
    cwd: str
    tool: str
    detail: str
    description: Optional[str]
    created_at_ms: int
    expires_at_ms: int
    high_risk: bool = True
    kind: str = "permission"
    options: list[dict] = field(default_factory=list)

    def to_dict(self) -> dict:
        return {
            "id": self.id,
            "source": self.source,
            "session": self.session,
            "project": self.project,
            "cwd": self.cwd,
            "tool": self.tool,
            "detail": self.detail,
            "description": self.description,
            "created_at_ms": self.created_at_ms,
            "expires_at_ms": self.expires_at_ms,
            "high_risk": self.high_risk,
            "kind": self.kind,
            "options": self.options,
        }


class _PendingEntry:
    def __init__(self, card: ApprovalCard):
        self.card = card
        self.event = threading.Event()
        self.decision: Optional[str] = None
        self.answer_value: Optional[str] = None
        self.done = False


class ApprovalStore:
    """Thread-safe queue of pending coding agent permission requests."""

    def __init__(self, phone_ttl_ms: int = 10_000):
        self._lock = threading.Lock()
        self._pending: dict[str, _PendingEntry] = {}
        self._phone_last_seen_ms: int = 0
        self._phone_ttl_ms = phone_ttl_ms

    def touch_phone(self, at_ms: Optional[int] = None):
        ts = at_ms if at_ms is not None else now_ms()
        with self._lock:
            self._phone_last_seen_ms = max(self._phone_last_seen_ms, ts)

    def is_phone_connected(self, at_ms: Optional[int] = None) -> bool:
        ts = at_ms if at_ms is not None else now_ms()
        with self._lock:
            return (ts - self._phone_last_seen_ms) < self._phone_ttl_ms

    def snapshot(self, at_ms: Optional[int] = None) -> list[dict]:
        ts = at_ms if at_ms is not None else now_ms()
        with self._lock:
            active = [
                entry.card.to_dict()
                for entry in self._pending.values()
                if not entry.done and entry.card.expires_at_ms > ts
            ]
        active.sort(key=lambda c: c["created_at_ms"])
        return active

    def enqueue_test_card(
        self,
        source: str = "Claude Code",
        tool_name: str = "Bash",
        command: str = "npm test -- --watch=false",
        cwd: str = "~/projects/tock",
        timeout_sec: int = 60,
        callback=None,
    ) -> ApprovalCard:
        """Create a non-blocking demo/test approval card for verifying the phone UI."""
        ts = now_ms()
        card = ApprovalCard(
            id=secrets.token_hex(6),
            source=source,
            session="test-session",
            project=project_name_from_cwd(cwd),
            cwd=cwd,
            tool=format_tool_title(tool_name),
            detail=command,
            description="Sample verification prompt triggered from Tock",
            created_at_ms=ts,
            expires_at_ms=ts + max(10, timeout_sec) * 1000,
            high_risk=is_high_risk(tool_name),
        )
        entry = _PendingEntry(card)
        with self._lock:
            self._pending[card.id] = entry

        def _waiter():
            entry.event.wait(timeout=max(10, timeout_sec))
            with self._lock:
                entry.done = True
                cur = self._pending.get(card.id)
                if cur is entry:
                    self._pending.pop(card.id, None)
            if callback:
                try:
                    callback(entry.decision)
                except Exception:
                    pass

        threading.Thread(target=_waiter, daemon=True).start()
        return card

    def ask_sync(self, card: ApprovalCard, require_phone: bool = True) -> Optional[str]:
        """Block the hook HTTP handler until the phone decides or timeout/withdraw occurs."""
        ts = now_ms()
        if require_phone and not self.is_phone_connected(ts):
            return None
        timeout_sec = max(0.0, (card.expires_at_ms - ts) / 1000.0)
        if timeout_sec <= 0:
            return None

        entry = _PendingEntry(card)
        with self._lock:
            self._pending[card.id] = entry

        try:
            entry.event.wait(timeout=timeout_sec)
            with self._lock:
                return entry.decision
        finally:
            with self._lock:
                entry.done = True
                cur = self._pending.get(card.id)
                if cur is entry:
                    self._pending.pop(card.id, None)

    def decide(self, approval_id: str, decision: str, value: Optional[str] = None, at_ms: Optional[int] = None) -> bool:
        ts = at_ms if at_ms is not None else now_ms()
        norm = decision.strip().lower()
        with self._lock:
            entry = self._pending.get(approval_id)
            if entry is None or entry.done or entry.card.expires_at_ms <= ts:
                return False
            if entry.card.kind == "question":
                if norm == "skip":
                    entry.decision = None
                elif norm == "answer" and value and value.strip():
                    entry.decision = value.strip()[:500]
                else:
                    return False
            else:
                if norm not in ("allow", "deny", "always"):
                    return False
                entry.decision = norm
            entry.done = True
            entry.event.set()
            return True

    def withdraw(
        self,
        source: str,
        session: str,
        tool: Optional[str] = None,
        detail: Optional[str] = None,
    ) -> int:
        if not session:
            return 0
        count = 0
        with self._lock:
            for entry in self._pending.values():
                c = entry.card
                if entry.done or c.source != source or c.session != session:
                    continue
                if tool is not None and (c.tool != tool or c.detail != detail):
                    continue
                entry.decision = None
                entry.done = True
                entry.event.set()
                count += 1
        return count


# ── Hook payload builders & handlers ──────────────────────────────────────────

def build_card_from_permission_input(
    payload: dict,
    source: str,
    timeout_sec: int = DEFAULT_TIMEOUT_SEC,
) -> Optional[ApprovalCard]:
    if not isinstance(payload, dict):
        return None
    tool = str(payload.get("tool_name") or "a tool")
    ti = payload.get("tool_input")
    if not isinstance(ti, dict):
        ti = {}
    cwd = str(payload.get("cwd") or "").strip()
    session_id = str(payload.get("session_id") or "")
    desc = ti.get("description")
    desc_str = desc.strip() if isinstance(desc, str) and desc.strip() else None
    ts = now_ms()
    shown_cwd = cwd if len(cwd) <= 1000 else "…" + cwd[-999:]
    return ApprovalCard(
        id=secrets.token_hex(6),
        source=source,
        session=session_id,
        project=project_name_from_cwd(cwd),
        cwd=shown_cwd,
        tool=format_tool_title(tool),
        detail=format_tool_detail(tool, ti),
        description=desc_str,
        created_at_ms=ts,
        expires_at_ms=ts + max(10, min(3600, timeout_sec)) * 1000,
        high_risk=is_high_risk(tool),
    )


def cursor_payload_to_permission_request(payload: dict) -> Optional[dict]:
    """Translate Cursor beforeShellExecution / beforeMCPExecution into standard permission shape."""
    if not isinstance(payload, dict):
        return None
    cwd = str(payload.get("cwd") or "").strip()
    if not cwd:
        roots = payload.get("workspace_roots")
        if isinstance(roots, list) and roots and isinstance(roots[0], str):
            cwd = roots[0].strip()

    ev = payload.get("hook_event_name")
    req: dict = {
        "cwd": cwd,
        "session_id": str(payload.get("conversation_id") or ""),
    }
    if ev == "beforeShellExecution":
        cmd = str(payload.get("command") or "").strip()
        if not cmd:
            return None
        req["tool_name"] = "Bash"
        req["tool_input"] = {"command": cmd}
    elif ev == "beforeMCPExecution":
        server = str(payload.get("mcp_server_name") or "mcp")
        tool = str(payload.get("tool_name") or "tool")
        ti = payload.get("tool_input")
        if isinstance(ti, str):
            try:
                parsed = json.loads(ti)
                ti = parsed if isinstance(parsed, dict) else {"input": ti}
            except Exception:
                ti = {"input": ti}
        elif not isinstance(ti, dict):
            ti = {}
        req["tool_name"] = f"mcp__{server}__{tool}"
        req["tool_input"] = ti
    else:
        return None
    return req


def handle_claude_or_codex_permission(
    payload: dict,
    store: ApprovalStore,
    source: str,
    timeout_sec: int = DEFAULT_TIMEOUT_SEC,
    require_phone: bool = True,
) -> Optional[dict]:
    card = build_card_from_permission_input(payload, source=source, timeout_sec=timeout_sec)
    if card is None:
        return None
    decision = store.ask_sync(card, require_phone=require_phone)
    if decision in ("allow", "always"):
        return {
            "hookSpecificOutput": {
                "hookEventName": "PermissionRequest",
                "decision": {"behavior": "allow"},
            }
        }
    if decision == "deny":
        return {
            "hookSpecificOutput": {
                "hookEventName": "PermissionRequest",
                "decision": {"behavior": "deny", "message": "Denied from Tock on your phone."},
            }
        }
    return None


def handle_claude_continued(payload: dict, store: ApprovalStore) -> int:
    if not isinstance(payload, dict):
        return 0
    session_id = str(payload.get("session_id") or "")
    if not session_id:
        return 0
    ev = payload.get("hook_event_name")
    if ev != "PostToolUse":
        return store.withdraw("Claude Code", session_id)
    tool = str(payload.get("tool_name") or "a tool")
    ti = payload.get("tool_input")
    if not isinstance(ti, dict):
        ti = {}
    return store.withdraw(
        "Claude Code",
        session_id,
        tool=format_tool_title(tool),
        detail=format_tool_detail(tool, ti),
    )


def handle_cursor_permission(
    payload: dict,
    store: ApprovalStore,
    timeout_sec: int = DEFAULT_TIMEOUT_SEC,
    require_phone: bool = True,
) -> Optional[dict]:
    req = cursor_payload_to_permission_request(payload)
    if req is None:
        return None
    card = build_card_from_permission_input(req, source="Cursor", timeout_sec=timeout_sec)
    if card is None:
        return None
    decision = store.ask_sync(card, require_phone=require_phone)
    if decision in ("allow", "always"):
        return {"permission": "allow"}
    if decision == "deny":
        return {
            "permission": "deny",
            "user_message": "Denied from Tock on your phone.",
            "agent_message": "The user denied this action from Tock on their phone.",
        }
    return None


# ── Local hook installer (Claude Code, Codex, Cursor) ─────────────────────────

def _hook_curl_command(port: int, endpoint: str, max_time: int = 3600) -> str:
    curl_bin = "curl.exe" if os.name == "nt" else "curl"
    suffix = " || exit 0" if max_time < 60 else " || true"
    return (
        f'{curl_bin} -s --noproxy 127.0.0.1 --max-time {max_time} '
        f'-X POST http://127.0.0.1:{port}{endpoint} '
        f'-H "Content-Type: application/json" --data-binary "@-"{suffix}'
    )


def _is_tock_hook(hook_obj: object, endpoint: str) -> bool:
    if not isinstance(hook_obj, dict):
        return False
    cmd = hook_obj.get("command")
    if not isinstance(cmd, str):
        return False
    return f"127.0.0.1:" in cmd and endpoint in cmd


def _claude_settings_path() -> Path:
    return Path.home() / ".claude" / "settings.json"


def _codex_hooks_path() -> Path:
    codex_home = os.environ.get("CODEX_HOME", "").strip()
    base = Path(codex_home) if codex_home else (Path.home() / ".codex")
    return base / "hooks.json"


def _cursor_hooks_path() -> Path:
    return Path.home() / ".cursor" / "hooks.json"


def _edit_claude_style_hooks_file(
    path: Path,
    endpoint: str,
    install: bool,
    port: int,
    timeout_sec: int,
    with_continued: bool = False,
) -> bool:
    data: dict = {}
    if path.exists():
        try:
            loaded = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                data = loaded
        except Exception:
            return False

    hooks = data.get("hooks")
    if not isinstance(hooks, dict):
        hooks = {}

    def _update_event(ev: str, ep: str, max_time: int, hook_timeout: int):
        groups = hooks.get(ev)
        if not isinstance(groups, list):
            groups = []
        cleaned_groups = []
        for g in groups:
            if isinstance(g, dict) and isinstance(g.get("hooks"), list):
                kept = [h for h in g["hooks"] if not _is_tock_hook(h, ep)]
                if kept:
                    g["hooks"] = kept
                    cleaned_groups.append(g)
            else:
                cleaned_groups.append(g)
        if install:
            entry = {
                "type": "command",
                "command": _hook_curl_command(port, ep, max_time=max_time),
                "timeout": hook_timeout,
            }
            group = {"hooks": [entry]} if ev == "UserPromptSubmit" else {"matcher": "*", "hooks": [entry]}
            cleaned_groups.append(group)
        if cleaned_groups:
            hooks[ev] = cleaned_groups
        else:
            hooks.pop(ev, None)

    _update_event("PermissionRequest", endpoint, max_time=timeout_sec, hook_timeout=timeout_sec + 15)
    if with_continued:
        for ev in ("PostToolUse", "UserPromptSubmit"):
            _update_event(ev, CLAUDE_CONTINUED_ENDPOINT, max_time=3, hook_timeout=10)

    if hooks:
        data["hooks"] = hooks
    else:
        data.pop("hooks", None)

    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    return True


def configure_claude_hooks(install: bool, port: int = 7439, timeout_sec: int = DEFAULT_TIMEOUT_SEC) -> bool:
    return _edit_claude_style_hooks_file(
        _claude_settings_path(),
        CLAUDE_ENDPOINT,
        install=install,
        port=port,
        timeout_sec=timeout_sec,
        with_continued=True,
    )


def configure_codex_hooks(install: bool, port: int = 7439, timeout_sec: int = DEFAULT_TIMEOUT_SEC) -> bool:
    return _edit_claude_style_hooks_file(
        _codex_hooks_path(),
        CODEX_ENDPOINT,
        install=install,
        port=port,
        timeout_sec=timeout_sec,
        with_continued=False,
    )


def configure_cursor_hooks(install: bool, port: int = 7439, timeout_sec: int = DEFAULT_TIMEOUT_SEC) -> bool:
    path = _cursor_hooks_path()
    data: dict = {"version": 1}
    if path.exists():
        try:
            loaded = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                data = loaded
        except Exception:
            return False

    hooks = data.get("hooks")
    if not isinstance(hooks, dict):
        hooks = {}

    if os.name == "nt":
        cmd = (
            "$ProgressPreference = 'SilentlyContinue'; "
            "try { $b = [Console]::In.ReadToEnd(); "
            f"$r = Invoke-WebRequest -UseBasicParsing -Method Post -Uri 'http://127.0.0.1:{port}{CURSOR_ENDPOINT}' "
            f"-ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($b)) -TimeoutSec {timeout_sec}; "
            "[Console]::Out.Write($r.Content) } catch { }; exit 0"
        )
    else:
        cmd = _hook_curl_command(port, CURSOR_ENDPOINT, max_time=timeout_sec)

    for ev in ("beforeShellExecution", "beforeMCPExecution"):
        arr = hooks.get(ev)
        if not isinstance(arr, list):
            arr = []
        arr = [h for h in arr if not _is_tock_hook(h, CURSOR_ENDPOINT)]
        if install:
            arr.append({"command": cmd})
        if arr:
            hooks[ev] = arr
        else:
            hooks.pop(ev, None)

    data["hooks"] = hooks
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    return True


def _check_claude_style_installed(path: Path, endpoint: str) -> bool:
    if not path.exists():
        return False
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        groups = data.get("hooks", {}).get("PermissionRequest", [])
        for g in groups:
            if isinstance(g, dict):
                for h in g.get("hooks", []):
                    if _is_tock_hook(h, endpoint):
                        return True
    except Exception:
        pass
    return False


def _check_cursor_installed(path: Path) -> bool:
    if not path.exists():
        return False
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        hooks = data.get("hooks", {})
        for ev in ("beforeShellExecution", "beforeMCPExecution"):
            for h in hooks.get(ev, []):
                if _is_tock_hook(h, CURSOR_ENDPOINT):
                    return True
    except Exception:
        pass
    return False


def hooks_status() -> dict[str, bool]:
    return {
        "claude": _check_claude_style_installed(_claude_settings_path(), CLAUDE_ENDPOINT),
        "codex": _check_claude_style_installed(_codex_hooks_path(), CODEX_ENDPOINT),
        "cursor": _check_cursor_installed(_cursor_hooks_path()),
    }


def configure_all_hooks(install: bool, port: int = 7439) -> dict[str, bool]:
    configure_claude_hooks(install, port=port)
    configure_codex_hooks(install, port=port)
    configure_cursor_hooks(install, port=port)
    return hooks_status()


store = ApprovalStore()
