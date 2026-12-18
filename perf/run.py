from __future__ import annotations

import argparse
import csv
import json
import math
import os
import platform
import shutil
import signal
import statistics
import subprocess
import time
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import build_opener, ProxyHandler


ROOT = Path(__file__).resolve().parents[1]
TOOLS = ROOT / ".perf-tools"
OUTPUT = ROOT / "perf" / "results"
JAR = ROOT / "target" / "currency-rate-parser-1.0.jar"
PORTS = {"baseline": 8080, "optimized": 8081}
HOST = "127.0.0.1"
LOCAL_HTTP = build_opener(ProxyHandler({}))
QUERY = "/answer?code=USD&date=2026-10-21"


def java_home():
    configured = os.environ.get("JAVA_HOME")
    homes = [Path(configured)] if configured else []
    homes.extend(sorted((Path.home() / ".jdks").glob("*17*")))
    for path in homes:
        if (path / "bin" / "java.exe").is_file() and (path / "bin" / "jcmd.exe").is_file():
            return path
    raise RuntimeError("Set JAVA_HOME to JDK 17")


def binary(tool, name):
    hits = list((TOOLS / tool).rglob(name))
    if len(hits) != 1:
        raise RuntimeError(f"Expected one {name} under {TOOLS / tool}; found {len(hits)}")
    return hits[0]


def get(port, endpoint, timeout=5):
    with LOCAL_HTTP.open(f"http://{HOST}:{port}{endpoint}", timeout=timeout) as response:
        return response.read()


def json_get(port, endpoint, timeout=5):
    return json.loads(get(port, endpoint, timeout))


def wait(port, endpoint, process, timeout=120):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        if process.poll() is not None:
            raise RuntimeError(f"Process {process.pid} exited with code {process.returncode} before {port}{endpoint}")
        try:
            return get(port, endpoint, timeout=1)
        except OSError:
            time.sleep(0.5)
    raise RuntimeError(f"Timed out waiting for {port}{endpoint}")


def start(args, working, log, env=None):
    with log.open("wb") as stream:
        return subprocess.Popen(
            list(map(str, args)),
            cwd=working,
            stdout=stream,
            stderr=subprocess.STDOUT,
            env=env,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )


def stop(process):
    if process and process.poll() is None:
        process.terminate()
        try:
            process.wait(10)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(10)


def save(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")


def start_stack(run_path):
    p = run_path / "stack"
    p.mkdir(exist_ok=True)
    processes = []
    try:
        prometheus = start([
            binary("prometheus", "prometheus.exe"),
            f"--config.file={ROOT / 'observability' / 'prometheus.yml'}",
            f"--storage.tsdb.path={p / 'prometheus-data'}",
            f"--web.listen-address={HOST}:9090",
        ], ROOT, p / "prometheus.log")
        processes.append(prometheus)
        jaeger = start([
            binary("jaeger", "jaeger.exe"), f"--config={ROOT / 'observability' / 'jaeger.yml'}",
        ], ROOT, p / "jaeger.log", os.environ | {"OTEL_TRACES_EXPORTER": "none"})
        processes.append(jaeger)
        grafana_path = binary("grafana", "grafana.exe")
        provisioning = p / "provisioning"
        shutil.copytree(ROOT / "observability" / "grafana" / "provisioning", provisioning, dirs_exist_ok=True)
        dashboards = provisioning / "dashboards"
        dashboards.mkdir(exist_ok=True)
        source = (ROOT / "observability" / "grafana").as_posix()
        (dashboards / "currency.yml").write_text(
            "apiVersion: 1\nproviders:\n  - name: Currency\n    orgId: 1\n    type: file\n"
            f"    options:\n      path: {json.dumps(source, ensure_ascii=False)}\n",
            encoding="utf-8", newline="\n",
        )
        for name in ("grafana-data","grafana-logs","grafana-plugins"):
            (p/name).mkdir(exist_ok=True)
        env = os.environ | {
            "GF_SERVER_HTTP_ADDR": HOST, "GF_SERVER_HTTP_PORT": "3000",
            "GF_PATHS_PROVISIONING": str(provisioning), "GF_PATHS_DATA": str(p / "grafana-data"),
            "GF_PATHS_LOGS": str(p / "grafana-logs"), "GF_PATHS_PLUGINS": str(p / "grafana-plugins"),
            "GF_ANALYTICS_REPORTING_ENABLED": "false", "GF_ANALYTICS_CHECK_FOR_UPDATES": "false",
            "GF_ANALYTICS_CHECK_FOR_PLUGIN_UPDATES": "false", "GF_AUTH_ANONYMOUS_ENABLED": "true",
            "GF_AUTH_ANONYMOUS_ORG_ROLE": "Viewer", "GF_AUTH_DISABLE_LOGIN_FORM": "true",
        }
        grafana = start(
            [grafana_path, "server", "--homepath", grafana_path.parent.parent], ROOT, p / "grafana.log", env
        )
        processes.append(grafana)
        wait(9090, "/-/ready", prometheus)
        wait(16686, "/", jaeger)
        wait(3000, "/api/dashboards/uid/upp-currency", grafana, 300)
        return processes
    except Exception:
        for process in reversed(processes):
            stop(process)
        raise


def app(java, run_path, name, port, seed=True, trace=False, fixture=False, diagnostics=False):
    gc_path = (run_path / (name + "-gc.log")).relative_to(ROOT).as_posix()
    args = [
        java, "-Xms128m", "-Xmx384m", "-XX:+UseG1GC",
        f"-Xlog:gc*=info:file={gc_path}:time,uptime,level,tags",
        "-jar", JAR, f"--server.address={HOST}", f"--server.port={port}",
        f"--spring.profiles.active={name if name in PORTS else 'optimized'}",
        f"--spring.application.name={'currency-source' if fixture else 'currency-rate-parser'}",
        "--app.scheduler.enabled=false",
        f"--app.fixture.enabled={str(fixture).lower()}",
        f"--app.diagnostics.enabled={str(diagnostics).lower()}",
        f"--management.tracing.enabled={str(trace).lower()}",
        f"--management.tracing.sampling.probability={1.0 if trace else 0.0}",
        f"--management.otlp.tracing.endpoint=http://{HOST}:4318/v1/traces",
        f"--app.source.url=http://{HOST}:8082/archive/%d/%02d/%02d/daily_json.js",
        f"--app.seed.days={2000 if seed else 0}",
        "--app.seed.end=2026-10-21",
    ]
    return start(args, ROOT, run_path / (name + ".log"))


def jmeter(java, run_path, port, label, threads, loops):
    output = run_path / (label + ".jtl")
    args = [
        java, "-Xms128m", "-Xmx384m",
        "-jar", binary("jmeter", "ApacheJMeter.jar"), "-n",
        "-t", ROOT / "perf" / "currency-reads.jmx",
        "-l", output, "-j", run_path / (label + ".log"),
        f"-Jport={port}", f"-Jthreads={threads}", f"-Jloops={loops}",
        "-Jjmeter.save.saveservice.output_format=csv", "-Jjmeter.save.saveservice.print_field_names=true",
        "-Jjmeter.save.saveservice.assertion_results_failure_message=true",
    ]
    proc = start(args, ROOT, run_path / (label + ".stdout"))
    try:
        if proc.wait(180):
            raise RuntimeError(f"JMeter failed: {label}; see {run_path}")
    finally:
        stop(proc)
    with output.open(encoding="utf-8-sig", newline="") as stream:
        rows = list(csv.DictReader(stream))
    if len(rows) != threads * loops:
        raise RuntimeError(f"{label}: expected {threads * loops} samples, got {len(rows)}")
    failed = sum(row["success"] != "true" for row in rows)
    first = min(int(row["timeStamp"]) for row in rows)
    last = max(int(row["timeStamp"]) + int(row["elapsed"]) for row in rows)
    elapsed = sorted(int(row["elapsed"]) for row in rows)
    return {
        "requests": len(rows), "errors": failed, "first_unix_ms": first, "last_unix_ms": last,
        "duration_s": round((last-first)/1000,3),
        "throughput_rps": round(len(rows)*1000/max(1,last-first),2),
        "mean_ms": round(statistics.mean(elapsed),2),
        "p50_ms": elapsed[math.ceil(0.5*len(elapsed))-1],
        "p95_ms": elapsed[math.ceil(0.95*len(elapsed))-1],
        "p99_ms": elapsed[math.ceil(0.99*len(elapsed))-1],
        "min_ms": elapsed[0], "max_ms": elapsed[-1],
    }


def java_command(java, args):
    return subprocess.check_output(
        [str(java), *map(str,args)], cwd=ROOT, stderr=subprocess.STDOUT, text=True, errors="replace",
        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
    ).strip()


def benchmark(java, run_path, threads, loops, visits):
    results = []
    order = ["baseline", "optimized", "optimized", "baseline", "baseline", "optimized"]
    for index,name in enumerate(order[:visits],1):
        port = PORTS[name]
        report_path = run_path / f"{index:02}-{name}"
        report_path.mkdir(exist_ok=True)
        proc = app(java, report_path, name, port, diagnostics=True)
        try:
            wait(port, "/actuator/health", proc)
            check = json_get(port, QUERY)
            if len(check)!=1 or check[0]["code"]!="USD" or check[0]["date"]!="2026-10-21" or check[0]["rate"]<=0:
                raise RuntimeError(f"Invalid functional probe for {name}: {check}")
            warm = jmeter(java, report_path, port, "warmup", threads, 60)
            if warm["errors"]: raise RuntimeError(f"{name}: warm-up has validation errors")
            measured = jmeter(java, report_path, port, "measured", threads, loops)
            print(index, name, measured, flush=True)
            scrape = get(port, "/actuator/prometheus").decode()
            relevant = [line for line in scrape.splitlines() if not line.startswith("#") and (
                line.startswith(("jvm_gc_pause_seconds_count", "jvm_gc_memory_allocated_bytes_total")) or
                line.startswith(("http_server_requests_seconds_count", "http_server_requests_seconds_sum"))
                and 'uri="/answer"' in line)]
            measured.update({"mode":name,"run":index,"actuator_excerpt":relevant})
            results.append(measured)
            snapshot = {"environment":{"os":platform.platform(),"logical_cpus":os.cpu_count(),
                       "jvm":java_command(java,["-version"]),"jmeter":"5.6.3",
                       "xms_mb":128,"xmx_mb":384,"gc":"G1"},
                       "workload":{"threads":threads,"loops":loops,"warmup_loops_per_thread":60,
                       "existing_rows":10000,"route":QUERY,"interval_ms":0,"tracing":False},
                       "runs":results}
            save(OUTPUT / "jmeter.json",snapshot)
            time.sleep(4)
            if measured["errors"]: raise RuntimeError(f"{name}: measured validation errors")
            try:
                plan = get(port, "/diagnostics/query-plan?code=USD&date=2026-10-21").decode("utf-8")
                (OUTPUT / ("query-plan-"+name+".txt")).write_text(plan,encoding="utf-8")
            except OSError as exc:
                print(f"{name} query plan not available: {exc}", flush=True)
        finally:
            stop(proc)
    return results


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--threads",type=int,default=8)
    parser.add_argument("--loops",type=int,default=350)
    parser.add_argument("--visits",type=int,choices=[2,4,6],default=6)
    parser.add_argument("--stack",action="store_true")
    parser.add_argument("--only-stack",action="store_true")
    parser.add_argument("--hold",action="store_true")
    parser.add_argument("--reuse",type=Path)
    ns = parser.parse_args()
    run_path = ns.reuse.resolve() if ns.reuse else TOOLS / "runs" / time.strftime("%Y%m%d-%H%M%S")
    if not run_path.is_relative_to((TOOLS/"runs").resolve()):
        raise RuntimeError("Run directory must be under .perf-tools/runs")
    run_path.mkdir(parents=True,exist_ok=True)
    if not ns.only_stack and not JAR.is_file():
        raise RuntimeError(f"Build the application before running: {JAR}")
    stack = []
    try:
        if ns.stack or ns.only_stack:
            stack = start_stack(run_path)
            print("Grafana http://127.0.0.1:3000/d/upp-currency, Jaeger http://127.0.0.1:16686",flush=True)
        if not ns.only_stack:
            benchmark(java_home()/"bin"/"java.exe", run_path, ns.threads, ns.loops, ns.visits)
        if (ns.hold and stack) or ns.only_stack:
            print("Observability available; Ctrl+C stops it",flush=True)
            while all(p.poll() is None for p in stack):
                time.sleep(1)
    except KeyboardInterrupt:
        pass
    finally:
        for process in reversed(stack):
            stop(process)


if __name__ == "__main__":
    main()
