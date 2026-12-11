#!/usr/bin/env python3
"""
Lightweight Prometheus Exporter for Docker Desktop (cgroups v2 / containerd).
Reads live CPU %, Memory Usage, and Memory Limit directly from /var/run/docker.sock
and exports them with exact container `name` labels for Prometheus & Grafana.
"""
import http.client
import json
import socket
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DOCKER_SOCK = "/var/run/docker.sock"
METRICS_CACHE = "# waiting for initial scrape\n"
CACHE_LOCK = threading.Lock()


class UnixHTTPConnection(http.client.HTTPConnection):
    def __init__(self, socket_path, timeout=5):
        super().__init__("localhost", timeout=timeout)
        self.socket_path = socket_path

    def connect(self):
        sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        sock.settimeout(self.timeout)
        sock.connect(self.socket_path)
        self.sock = sock


def docker_get(path, timeout=5):
    conn = UnixHTTPConnection(DOCKER_SOCK, timeout=timeout)
    try:
        conn.request("GET", path)
        resp = conn.getresponse()
        return json.loads(resp.read().decode("utf-8"))
    finally:
        conn.close()


def fetch_container_metric(container):
    cid = container["Id"]
    names = container.get("Names") or []
    cname = names[0].lstrip("/") if names else cid[:12]
    if not cname.startswith("pc1-"):
        return None
    try:
        stats = docker_get(f"/containers/{cid}/stats?stream=false", timeout=4)
        cpu_stats = stats.get("cpu_stats", {})
        precpu_stats = stats.get("precpu_stats", {})
        cpu_delta = cpu_stats.get("cpu_usage", {}).get("total_usage", 0) - precpu_stats.get("cpu_usage", {}).get("total_usage", 0)
        sys_delta = cpu_stats.get("system_cpu_usage", 0) - precpu_stats.get("system_cpu_usage", 0)
        online_cpus = cpu_stats.get("online_cpus") or len(cpu_stats.get("cpu_usage", {}).get("percpu_usage") or [1])
        cpu_pct = (cpu_delta / sys_delta) * online_cpus * 100.0 if sys_delta > 0 and cpu_delta >= 0 else 0.0

        mem_stats = stats.get("memory_stats", {})
        inactive_file = mem_stats.get("stats", {}).get("inactive_file", 0)
        mem_used = max(0, mem_stats.get("usage", 0) - inactive_file)
        mem_limit = mem_stats.get("limit", 0)
        return (cname, cpu_pct, mem_used, mem_limit)
    except Exception:
        return None


def collector_loop():
    global METRICS_CACHE
    while True:
        try:
            containers = docker_get("/containers/json")
            with ThreadPoolExecutor(max_workers=12) as pool:
                results = [r for r in pool.map(fetch_container_metric, containers) if r is not None]

            lines = [
                "# HELP pc1_container_cpu_percent Container CPU usage percentage",
                "# TYPE pc1_container_cpu_percent gauge",
                "# HELP pc1_container_memory_bytes Container working-set memory usage in bytes",
                "# TYPE pc1_container_memory_bytes gauge",
                "# HELP pc1_container_memory_limit_bytes Container configured memory limit in bytes",
                "# TYPE pc1_container_memory_limit_bytes gauge",
            ]
            for cname, cpu_pct, mem_used, mem_limit in sorted(results):
                lines.append(f'pc1_container_cpu_percent{{name="{cname}"}} {cpu_pct:.2f}')
                lines.append(f'pc1_container_memory_bytes{{name="{cname}"}} {mem_used}')
                lines.append(f'pc1_container_memory_limit_bytes{{name="{cname}"}} {mem_limit}')

            with CACHE_LOCK:
                METRICS_CACHE = "\n".join(lines) + "\n"
        except Exception as exc:
            with CACHE_LOCK:
                METRICS_CACHE = f"# error: {exc}\n"
        time.sleep(3)


class MetricsHandler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/metrics":
            with CACHE_LOCK:
                payload = METRICS_CACHE.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/plain; version=0.0.4; charset=utf-8")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
        else:
            self.send_response(200)
            self.end_headers()
            self.wfile.write(b"OK\n")

    def log_message(self, format, *args):
        return


if __name__ == "__main__":
    t = threading.Thread(target=collector_loop, daemon=True)
    t.start()
    ThreadingHTTPServer(("0.0.0.0", 8080), MetricsHandler).serve_forever()
