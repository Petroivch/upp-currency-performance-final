from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from hashlib import file_digest
from pathlib import Path
from shutil import copyfileobj
import tarfile
from urllib.request import urlopen
import zipfile


ROOT = Path(__file__).resolve().parents[1] / ".perf-tools"
TOOLS = {
    "jmeter": (
        "https://downloads.apache.org/jmeter/binaries/apache-jmeter-5.6.3.zip", "zip",
        "1977a9c9e366a35441d37f7ec45bbbb6c520e44231ce0e44045e68a080ee3770",
    ),
    "prometheus": (
        "https://github.com/prometheus/prometheus/releases/download/v3.13.7/prometheus-3.13.7.windows-amd64.zip", "zip",
        "425a8f6abe9c251f3534803b45db1af59bda57449e2c294df3250b78085546a8",
    ),
    "grafana": (
        "https://dl.grafana.com/grafana/release/13.4.0/grafana_13.4.0_47910217634_windows_amd64.tar.gz", "tar.gz",
        "f08399b77b1725de5bdd127d819c642ce8c90bd00ace72f7a7215916ce610029",
    ),
    "jaeger": (
        "https://github.com/jaegertracing/jaeger/releases/download/v2.23.0/jaeger-2.23.0-windows-amd64.zip", "zip",
        "56eccf9d72df52b65fc1bcbe0cb3c9cd566681de99274f1e8ecf07a7f9bf9f4c",
    ),
    "visualvm": (
        "https://github.com/oracle/visualvm/releases/download/2.2.2/visualvm_222.zip", "zip",
        "5c234f3b241b9d6c33ed4223f86fbf53604da19253884d6eaec28f8b50d1e0b1",
    ),
}


def verified(path, sha256):
    if not path.is_file():
        return False
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest() == sha256


def install(name):
    url, kind, sha256 = TOOLS[name]
    archive = ROOT / (name + "." + kind)
    dest = ROOT / name
    mark = dest / ".sha256"
    if mark.is_file() and mark.read_text(encoding="ascii").strip() == sha256:
        print(f"{name}: ready", flush=True)
        return
    if not verified(archive, sha256):
        temp = archive.with_suffix(archive.suffix + ".partial")
        print(f"{name}: downloading", flush=True)
        with urlopen(url, timeout=60) as response, temp.open("wb") as stream:
            copyfileobj(response, stream)
        if not verified(temp, sha256):
            raise RuntimeError(f"{name}: SHA-256 mismatch; not extracted")
        temp.replace(archive)
    dest.mkdir(exist_ok=True)
    if kind == "zip":
        with zipfile.ZipFile(archive) as source:
            if not all((dest / file).resolve().is_relative_to(dest.resolve()) for file in source.namelist()):
                raise RuntimeError(f"{name}: unsafe archive path")
            source.extractall(dest)
    else:
        with tarfile.open(archive) as source:
            source.extractall(dest, filter="data")
    mark.write_text(sha256 + "\n", encoding="ascii")
    print(f"{name}: ready", flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("tools", nargs="*")
    ns = parser.parse_args()
    names = tuple(dict.fromkeys(ns.tools)) or tuple(TOOLS)
    unknown = set(names) - TOOLS.keys()
    if unknown:
        parser.error(f"unknown tools: {', '.join(sorted(unknown))}")
    ROOT.mkdir(exist_ok=True)
    with ThreadPoolExecutor(max_workers=4) as pool:
        list(pool.map(install, names))


if __name__ == "__main__":
    main()
