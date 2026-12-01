"""
system_stats.py – Cross-platform Windows, macOS, and Linux hardware & agent telemetry.

Modeled after PhoneBox's SystemMonitor / UnixSystem / BatteryMonitor architecture
using native OS interfaces (/proc, /sys, Mach host_statistics, vm_stat, ioreg, pmset,
Win32 kernel32 GetSystemTimes / GlobalMemoryStatusEx / GetSystemPowerStatus)
without requiring heavy external dependencies.
"""

from __future__ import annotations

import ctypes
import os
import platform
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
from collections import deque
from pathlib import Path
from typing import Optional

_GB = 1024.0 * 1024.0 * 1024.0


# ── Pure parsers (unit-testable across all platforms) ─────────────────────────

def parse_mac_vm_stat(vm_text: str, total_mem_bytes: int) -> tuple[float, float]:
    """Return (used_gb, total_gb) from macOS vm_stat output and hw.memsize."""
    if total_mem_bytes <= 0:
        return 0.0, 0.0
    ps_match = re.search(r"page size of (\d+) bytes", vm_text)
    page_size = int(ps_match.group(1)) if ps_match else 4096

    def _pages(label: str) -> int:
        m = re.search(rf"{re.escape(label)}:\s+(\d+)", vm_text)
        return int(m.group(1)) if m else 0

    anon = _pages("Anonymous pages")
    app_pages = max(0, anon - _pages("Pages purgeable")) if anon > 0 else _pages("Pages active")
    used_bytes = (app_pages + _pages("Pages wired down") + _pages("Pages occupied by compressor")) * page_size
    used_bytes = min(used_bytes, total_mem_bytes)
    return round(used_bytes / _GB, 1), round(total_mem_bytes / _GB, 1)


def parse_mac_pmset_battery(pmset_text: str) -> tuple[Optional[int], Optional[bool]]:
    """Return (percent, charging) from `pmset -g batt`."""
    for line in pmset_text.splitlines():
        if "InternalBattery" not in line and "%" not in line:
            continue
        m = re.search(r"(\d{1,3})%", line)
        if not m:
            continue
        pct = max(0, min(100, int(m.group(1))))
        lower = line.lower()
        charging = ("charging" in lower and "discharging" not in lower) or "finishing charge" in lower or "charged;" in lower
        return pct, charging
    return None, None


def parse_mac_ioreg_gpu(ioreg_text: str) -> tuple[Optional[str], Optional[float]]:
    """Extract primary GPU name and utilization % from `ioreg -r -d 1 -w 0 -c IOAccelerator`."""
    for entry in ioreg_text.split("+-o "):
        util_m = re.search(r'"Device Utilization %"\s*=\s*(\d+)', entry)
        if not util_m:
            continue
        pct = max(0.0, min(100.0, float(util_m.group(1))))
        mod_m = re.search(r'"model"\s*=\s*"([^"]+)"', entry)
        name = mod_m.group(1).strip() if mod_m else "Apple GPU"
        return name, pct
    return None, None


def parse_mac_netstat(netstat_text: str) -> tuple[int, int]:
    """Sum (rx_bytes, tx_bytes) across non-loopback Link rows of `netstat -ibn`."""
    rx = 0
    tx = 0
    seen_ifaces: set[str] = set()
    for line in netstat_text.splitlines()[1:]:
        cols = line.split()
        if len(cols) < 10:
            continue
        iface = cols[0]
        if iface.startswith("lo") or not cols[2].startswith("<Link#"):
            continue
        if iface in seen_ifaces:
            continue
        try:
            ib = int(cols[6])
            ob = int(cols[9])
        except ValueError:
            continue
        seen_ifaces.add(iface)
        rx += ib
        tx += ob
    return rx, tx


def parse_linux_stat(proc_stat: str) -> tuple[int, int]:
    """Return (idle_ticks, total_ticks) from the first `cpu` line of /proc/stat."""
    first = proc_stat.splitlines()[0] if proc_stat else ""
    parts = first.split()[1:9]
    if len(parts) < 4:
        return 0, 0
    vals = [int(x) for x in parts]
    idle = vals[3] + (vals[4] if len(vals) > 4 else 0)
    return idle, sum(vals)


def parse_linux_meminfo(meminfo_text: str) -> tuple[float, float]:
    """Return (used_gb, total_gb) from /proc/meminfo."""
    vals_kb: dict[str, int] = {}
    for line in meminfo_text.splitlines():
        if ":" not in line:
            continue
        k, rest = line.split(":", 1)
        toks = rest.strip().split()
        if toks and toks[0].isdigit():
            vals_kb[k.strip()] = int(toks[0])
    tot_kb = vals_kb.get("MemTotal", 0)
    if tot_kb <= 0:
        return 0.0, 0.0
    avail_kb = vals_kb.get("MemAvailable", vals_kb.get("MemFree", 0))
    used_bytes = max(0, tot_kb - avail_kb) * 1024
    tot_bytes = tot_kb * 1024
    return round(used_bytes / _GB, 1), round(tot_bytes / _GB, 1)


def parse_linux_net_dev(net_dev_text: str) -> tuple[int, int]:
    """Sum (rx_bytes, tx_bytes) from /proc/net/dev excluding loopback."""
    rx = 0
    tx = 0
    for line in net_dev_text.splitlines()[2:]:
        if ":" not in line:
            continue
        iface, data = line.split(":", 1)
        if iface.strip() == "lo":
            continue
        cols = data.split()
        if len(cols) >= 9:
            try:
                rx += int(cols[0])
                tx += int(cols[8])
            except ValueError:
                pass
    return rx, tx


def parse_nvidia_smi_line(line: str) -> tuple[Optional[str], Optional[float], Optional[float]]:
    """Parse `nvidia-smi --query-gpu=name,utilization.gpu,temperature.gpu --format=csv,noheader,nounits`."""
    parts = [p.strip() for p in line.strip().split(",")]
    if len(parts) < 2:
        return None, None, None
    name = parts[0] or "NVIDIA GPU"
    try:
        util = max(0.0, min(100.0, float(parts[1])))
    except ValueError:
        util = None
    temp = None
    if len(parts) >= 3:
        try:
            temp = float(parts[2])
        except ValueError:
            temp = None
    return name, util, temp


def detect_active_agent_names(process_lines: str) -> list[str]:
    """Identify active AI coding agents from process command list."""
    lower = process_lines.lower()
    agents: list[str] = []
    markers = (
        ("Claude Code", (r"\bclaude\b", "claude-code")),
        ("Codex", (r"\bcodex\b",)),
        ("Cursor", ("cursor.app", r"\bcursor\b")),
        ("OpenCode", (r"\bopencode\b",)),
        ("Gemini CLI", (r"\bgemini\b",)),
        ("Windsurf", ("windsurf",)),
        ("Antigravity", ("antigravity",)),
    )
    for label, patterns in markers:
        for pat in patterns:
            if pat.startswith(r"\b"):
                if re.search(pat, lower):
                    agents.append(label)
                    break
            elif pat in lower:
                agents.append(label)
                break
    return agents


# ── Native OS samplers ────────────────────────────────────────────────────────

def _run_cmd(args: list[str], timeout: float = 2.0) -> str:
    try:
        kwargs = {"capture_output": True, "text": True, "timeout": timeout}
        if os.name == "nt":
            kwargs["creationflags"] = getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000)
        res = subprocess.run(args, **kwargs)
        return res.stdout if res.returncode == 0 else ""
    except Exception:
        return ""


class _MacCpuSampler:
    def __init__(self):
        self._libc = None
        try:
            self._libc = ctypes.CDLL("/usr/lib/libSystem.dylib")
            class _HostCpuLoadInfo(ctypes.Structure):
                _fields_ = [("cpu_ticks", ctypes.c_uint32 * 4)]
            self._struct = _HostCpuLoadInfo
        except Exception:
            self._libc = None
            self._struct = None

    def read_ticks(self) -> tuple[int, int]:
        if not self._libc or not self._struct:
            return 0, 0
        try:
            info = self._struct()
            count = ctypes.c_int(4)
            rc = self._libc.host_statistics(self._libc.mach_host_self(), 3, ctypes.byref(info), ctypes.byref(count))
            if rc != 0:
                return 0, 0
            ticks = list(info.cpu_ticks)
            return int(ticks[2]), int(sum(ticks))
        except Exception:
            return 0, 0


class _WinCpuSampler:
    def __init__(self):
        self._k32 = None
        if os.name == "nt":
            try:
                self._k32 = ctypes.windll.kernel32
                class _FILETIME(ctypes.Structure):
                    _fields_ = [("dwLowDateTime", ctypes.c_uint32), ("dwHighDateTime", ctypes.c_uint32)]
                self._ft = _FILETIME
            except Exception:
                self._k32 = None
                self._ft = None

    def read_ticks(self) -> tuple[int, int]:
        if not self._k32 or not self._ft:
            return 0, 0
        try:
            idle, kernel, user = self._ft(), self._ft(), self._ft()
            if not self._k32.GetSystemTimes(ctypes.byref(idle), ctypes.byref(kernel), ctypes.byref(user)):
                return 0, 0
            def _to_i(f):
                return (f.dwHighDateTime << 32) | f.dwLowDateTime
            i = _to_i(idle)
            tot = _to_i(kernel) + _to_i(user)
            return i, tot
        except Exception:
            return 0, 0


def _read_cpu_name() -> str:
    if sys.platform == "darwin":
        out = _run_cmd(["sysctl", "-n", "machdep.cpu.brand_string"]).strip()
        return out or (platform.processor() or "Apple Silicon")
    if sys.platform.startswith("linux"):
        try:
            txt = Path("/proc/cpuinfo").read_text(errors="replace")
            for key in ("model name", "Model", "Hardware"):
                m = re.search(rf"^{key}\s*:\s*(.+)$", txt, re.MULTILINE)
                if m:
                    return m.group(1).strip()
        except OSError:
            pass
        return platform.processor() or "Linux CPU"
    if os.name == "nt":
        try:
            import winreg
            key = winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"HARDWARE\DESCRIPTION\System\CentralProcessor\0")
            val, _ = winreg.QueryValueEx(key, "ProcessorNameString")
            if str(val).strip():
                return str(val).strip()
        except Exception:
            pass
        return platform.processor() or "Windows CPU"
    return platform.processor() or "CPU"


def _read_os_label() -> tuple[str, str]:
    if sys.platform == "darwin":
        ver = platform.mac_ver()[0] or ""
        return "macOS", ver
    if os.name == "nt":
        return "Windows", platform.release() or ""
    pretty = ""
    try:
        os_rel = Path("/etc/os-release").read_text(errors="replace")
        m = re.search(r'^PRETTY_NAME="([^"]+)"', os_rel, re.MULTILINE)
        if m:
            pretty = m.group(1).strip()
    except OSError:
        pass
    return "Linux", pretty or platform.release()


def _read_memory() -> tuple[float, float]:
    if sys.platform == "darwin":
        tot_s = _run_cmd(["sysctl", "-n", "hw.memsize"]).strip()
        vm = _run_cmd(["vm_stat"])
        tot = int(tot_s) if tot_s.isdigit() else 0
        return parse_mac_vm_stat(vm, tot)
    if sys.platform.startswith("linux"):
        try:
            return parse_linux_meminfo(Path("/proc/meminfo").read_text(errors="replace"))
        except OSError:
            return 0.0, 0.0
    if os.name == "nt":
        try:
            class _MEMSTATUSEX(ctypes.Structure):
                _fields_ = [
                    ("dwLength", ctypes.c_uint32),
                    ("dwMemoryLoad", ctypes.c_uint32),
                    ("ullTotalPhys", ctypes.c_uint64),
                    ("ullAvailPhys", ctypes.c_uint64),
                    ("ullTotalPageFile", ctypes.c_uint64),
                    ("ullAvailPageFile", ctypes.c_uint64),
                    ("ullTotalVirtual", ctypes.c_uint64),
                    ("ullAvailVirtual", ctypes.c_uint64),
                    ("ullAvailExtendedVirtual", ctypes.c_uint64),
                ]
            st = _MEMSTATUSEX()
            st.dwLength = ctypes.sizeof(_MEMSTATUSEX)
            if ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(st)):
                used = max(0, st.ullTotalPhys - st.ullAvailPhys)
                return round(used / _GB, 1), round(st.ullTotalPhys / _GB, 1)
        except Exception:
            pass
    return 0.0, 0.0


def _read_disk() -> tuple[float, float]:
    try:
        target = (os.environ.get("SystemDrive", "C:") + "\\") if os.name == "nt" else "/"
        du = shutil.disk_usage(target)
        return round(du.used / _GB, 1), round(du.total / _GB, 1)
    except Exception:
        return 0.0, 0.0


def _read_uptime_sec() -> int:
    if sys.platform == "darwin":
        out = _run_cmd(["sysctl", "-n", "kern.boottime"])
        m = re.search(r"sec\s*=\s*(\d+)", out)
        if m:
            return max(0, int(time.time()) - int(m.group(1)))
    elif sys.platform.startswith("linux"):
        try:
            first = Path("/proc/uptime").read_text().split()[0]
            return max(0, int(float(first)))
        except Exception:
            pass
    elif os.name == "nt":
        try:
            return max(0, int(ctypes.windll.kernel32.GetTickCount64() // 1000))
        except Exception:
            pass
    return 0


def _read_cpu_temp() -> Optional[float]:
    if sys.platform.startswith("linux"):
        hwmon = Path("/sys/class/hwmon")
        if hwmon.exists():
            preferred = ("k10temp", "zenpower", "coretemp", "cpu_thermal", "soc_thermal", "acpitz")
            entries: list[tuple[int, Path]] = []
            try:
                for d in hwmon.iterdir():
                    name_file = d / "name"
                    if not name_file.exists():
                        continue
                    name = name_file.read_text(errors="replace").strip()
                    if name in preferred:
                        entries.append((preferred.index(name), d))
            except OSError:
                return None
            entries.sort(key=lambda x: x[0])
            for _, d in entries:
                tf = d / "temp1_input"
                try:
                    if tf.exists():
                        milli = float(tf.read_text().strip())
                        return round(milli / 1000.0, 1)
                except Exception:
                    continue
    return None


def _read_battery() -> tuple[Optional[int], Optional[bool]]:
    if sys.platform == "darwin":
        return parse_mac_pmset_battery(_run_cmd(["pmset", "-g", "batt"]))
    if sys.platform.startswith("linux"):
        ps = Path("/sys/class/power_supply")
        if ps.exists():
            try:
                for d in sorted(ps.iterdir()):
                    if not d.name.startswith("BAT"):
                        continue
                    cap_f = d / "capacity"
                    st_f = d / "status"
                    if cap_f.exists():
                        pct = max(0, min(100, int(cap_f.read_text().strip())))
                        status = st_f.read_text().strip().lower() if st_f.exists() else ""
                        return pct, status in ("charging", "full")
            except Exception:
                pass
        return None, None
    if os.name == "nt":
        try:
            class _SPS(ctypes.Structure):
                _fields_ = [
                    ("ACLineStatus", ctypes.c_ubyte),
                    ("BatteryFlag", ctypes.c_ubyte),
                    ("BatteryLifePercent", ctypes.c_ubyte),
                    ("SystemStatusFlag", ctypes.c_ubyte),
                    ("BatteryLifeTime", ctypes.c_uint32),
                    ("BatteryFullLifeTime", ctypes.c_uint32),
                ]
            sps = _SPS()
            if ctypes.windll.kernel32.GetSystemPowerStatus(ctypes.byref(sps)):
                if sps.BatteryFlag != 128 and sps.BatteryLifePercent <= 100:
                    return int(sps.BatteryLifePercent), (sps.ACLineStatus == 1)
        except Exception:
            pass
    return None, None


def _read_gpu() -> tuple[Optional[str], Optional[float], Optional[float]]:
    if sys.platform == "darwin":
        name, pct = parse_mac_ioreg_gpu(_run_cmd(["ioreg", "-r", "-d", "1", "-w", "0", "-c", "IOAccelerator"], timeout=3.0))
        return name, pct, None

    nvidia_smi = shutil.which("nvidia-smi")
    if nvidia_smi:
        out = _run_cmd(
            [nvidia_smi, "--query-gpu=name,utilization.gpu,temperature.gpu", "--format=csv,noheader,nounits"],
            timeout=2.5,
        )
        if out.strip():
            return parse_nvidia_smi_line(out.strip().splitlines()[0])

    if sys.platform.startswith("linux"):
        drm = Path("/sys/class/drm")
        if drm.exists():
            try:
                for card in sorted(drm.glob("card*/device/gpu_busy_percent")):
                    pct = max(0.0, min(100.0, float(card.read_text().strip())))
                    return "Integrated / AMD GPU", pct, None
            except Exception:
                pass
    return None, None, None


def _read_net_bytes() -> tuple[int, int]:
    if sys.platform == "darwin":
        return parse_mac_netstat(_run_cmd(["netstat", "-ibn"]))
    if sys.platform.startswith("linux"):
        try:
            return parse_linux_net_dev(Path("/proc/net/dev").read_text(errors="replace"))
        except OSError:
            return 0, 0
    if os.name == "nt":
        out = _run_cmd(["netstat", "-e"], timeout=2.0)
        for line in out.splitlines():
            cols = line.split()
            if len(cols) >= 3 and cols[0].lower().startswith("bytes"):
                try:
                    return int(cols[1]), int(cols[2])
                except ValueError:
                    pass
    return 0, 0


def _read_active_agents() -> list[str]:
    if os.name == "nt":
        txt = _run_cmd(["tasklist", "/FO", "CSV", "/NH"], timeout=2.0)
    else:
        txt = _run_cmd(["ps", "-eo", "comm="], timeout=2.0)
    return detect_active_agent_names(txt)


# ── Background Sampler ────────────────────────────────────────────────────────

class SystemStatsMonitor:
    """Thread-safe 1.5s background sampler so /system_stats replies immediately."""

    def __init__(self):
        self._lock = threading.Lock()
        self._stop = threading.Event()
        self._started = False
        self._hostname = socket.gethostname()
        self._os_name, self._os_ver = _read_os_label()
        self._cpu_name = _read_cpu_name()
        self._cpu_history: deque[float] = deque(maxlen=24)
        self._ram_history: deque[float] = deque(maxlen=24)
        self._mac_cpu = _MacCpuSampler() if sys.platform == "darwin" else None
        self._win_cpu = _WinCpuSampler() if os.name == "nt" else None
        self._latest: dict = {}

    def start(self):
        with self._lock:
            if self._started:
                return
            self._started = True
        # Populate immediate baseline snapshot synchronously (except CPU delta)
        self._refresh_initial()
        t = threading.Thread(target=self._loop, name="tock-sys-stats", daemon=True)
        t.start()

    def stop(self):
        self._stop.set()

    def _read_cpu_ticks(self) -> tuple[int, int]:
        if sys.platform == "darwin" and self._mac_cpu is not None:
            return self._mac_cpu.read_ticks()
        if sys.platform.startswith("linux"):
            try:
                return parse_linux_stat(Path("/proc/stat").read_text(errors="replace"))
            except OSError:
                return 0, 0
        if os.name == "nt" and self._win_cpu is not None:
            return self._win_cpu.read_ticks()
        return 0, 0

    def _refresh_initial(self):
        ram_used, ram_total = _read_memory()
        ram_pct = round((ram_used / ram_total) * 100.0, 1) if ram_total > 0 else 0.0
        disk_used, disk_total = _read_disk()
        disk_pct = round((disk_used / disk_total) * 100.0, 1) if disk_total > 0 else 0.0
        gpu_name, gpu_pct, gpu_temp = _read_gpu()
        batt_pct, batt_chg = _read_battery()
        snap = {
            "hostname": self._hostname,
            "os": self._os_name,
            "os_version": self._os_ver,
            "cpu_name": self._cpu_name,
            "cpu_pct": 0.0,
            "cpu_temp_c": _read_cpu_temp(),
            "ram_used_gb": ram_used,
            "ram_total_gb": ram_total,
            "ram_pct": ram_pct,
            "gpu_name": gpu_name,
            "gpu_pct": gpu_pct,
            "gpu_temp_c": gpu_temp,
            "disk_used_gb": disk_used,
            "disk_total_gb": disk_total,
            "disk_pct": disk_pct,
            "net_down_bps": 0.0,
            "net_up_bps": 0.0,
            "battery_pct": batt_pct,
            "battery_charging": batt_chg,
            "uptime_sec": _read_uptime_sec(),
            "cpu_history": [0.0],
            "ram_history": [ram_pct],
            "active_agents": _read_active_agents(),
        }
        with self._lock:
            self._latest = snap

    def _loop(self):
        idle0, tot0 = self._read_cpu_ticks()
        rx0, tx0 = _read_net_bytes()
        t0 = time.monotonic()

        disk_used, disk_total = _read_disk()
        gpu_name, gpu_pct, gpu_temp = _read_gpu()
        batt_pct, batt_chg = _read_battery()
        active_agents = _read_active_agents()
        tick = 0

        while not self._stop.wait(1.5):
            tick += 1
            t1 = time.monotonic()
            dt = max(0.2, t1 - t0)
            t0 = t1

            idle1, tot1 = self._read_cpu_ticks()
            d_tot = tot1 - tot0
            d_idle = idle1 - idle0
            idle0, tot0 = idle1, tot1
            if d_tot > 0:
                cpu_pct = round(max(0.0, min(100.0, 100.0 * (d_tot - d_idle) / d_tot)), 1)
            else:
                cpu_pct = self._latest.get("cpu_pct", 0.0)

            rx1, tx1 = _read_net_bytes()
            down_bps = max(0.0, (rx1 - rx0) / dt) if rx0 > 0 and rx1 >= rx0 else 0.0
            up_bps = max(0.0, (tx1 - tx0) / dt) if tx0 > 0 and tx1 >= tx0 else 0.0
            rx0, tx0 = rx1, tx1

            ram_used, ram_total = _read_memory()
            ram_pct = round((ram_used / ram_total) * 100.0, 1) if ram_total > 0 else 0.0
            cpu_temp = _read_cpu_temp()

            # Slower-changing peripherals sampled cleanly every ~4.5s - ~15s
            if tick % 2 == 0:
                gpu_name, gpu_pct, gpu_temp = _read_gpu()
                active_agents = _read_active_agents()
            if tick % 10 == 0:
                disk_used, disk_total = _read_disk()
                batt_pct, batt_chg = _read_battery()

            disk_pct = round((disk_used / disk_total) * 100.0, 1) if disk_total > 0 else 0.0

            with self._lock:
                self._cpu_history.append(cpu_pct)
                self._ram_history.append(ram_pct)
                self._latest = {
                    "hostname": self._hostname,
                    "os": self._os_name,
                    "os_version": self._os_ver,
                    "cpu_name": self._cpu_name,
                    "cpu_pct": cpu_pct,
                    "cpu_temp_c": cpu_temp,
                    "ram_used_gb": ram_used,
                    "ram_total_gb": ram_total,
                    "ram_pct": ram_pct,
                    "gpu_name": gpu_name,
                    "gpu_pct": gpu_pct,
                    "gpu_temp_c": gpu_temp,
                    "disk_used_gb": disk_used,
                    "disk_total_gb": disk_total,
                    "disk_pct": disk_pct,
                    "net_down_bps": round(down_bps, 1),
                    "net_up_bps": round(up_bps, 1),
                    "battery_pct": batt_pct,
                    "battery_charging": batt_chg,
                    "uptime_sec": _read_uptime_sec(),
                    "cpu_history": list(self._cpu_history),
                    "ram_history": list(self._ram_history),
                    "active_agents": list(active_agents),
                }

    def snapshot(self) -> dict:
        if not self._started:
            self.start()
        with self._lock:
            return dict(self._latest)


monitor = SystemStatsMonitor()
