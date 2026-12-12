"""Build the Cloudflare Pages site from the latest public neoHMCL release."""

import hashlib
from concurrent.futures import ThreadPoolExecutor
import html
import json
import os
from pathlib import Path
import re
import shutil
import tempfile
import time
from urllib.error import URLError
from urllib.request import Request, urlopen


SITE = Path(__file__).resolve().parent
ROOT = SITE.parent
REPO = "ddjyx/neoHMCL"
PACKAGES = (
    ("Windows", "windows-latest-", "exe"),
    ("macOS / Java", "macos-latest-", "jar"),
    ("Linux / Debian", "ubuntu-latest-", "deb"),
    ("Linux / Shell", "ubuntu-latest-", "sh"),
)


def download(asset, path):
    for attempt in range(3):
        # Request a fresh signed URL for the release asset on every attempt.
        request = Request(f"{asset['url']}?download={time.time_ns()}", headers={"Accept": "application/octet-stream", "User-Agent": "neoHMCL-Pages"})
        try:
            with urlopen(request, timeout=90) as source, path.open("wb") as dest:
                shutil.copyfileobj(source, dest)
            with path.open("rb") as file:
                digest = hashlib.file_digest(file, "sha256").hexdigest()
            if f"sha256:{digest}" != asset["digest"] or path.stat().st_size != asset["size"]:
                raise ValueError(f"Release integrity check failed for {path.name}")
            print(f"Verified {path.name}", flush=True)
            return digest
        except (URLError, OSError, ValueError):
            if attempt == 2:
                raise
            time.sleep(2 ** attempt)


def build(output):
    headers = {"User-Agent": "neoHMCL-Pages", "Accept": "application/vnd.github+json"}
    if token := os.environ.get("GITHUB_TOKEN"):
        headers["Authorization"] = f"Bearer {token}"
    request = Request(f"https://api.github.com/repos/{REPO}/releases/latest", headers=headers)
    with urlopen(request, timeout=60) as response:
        release = json.load(response)
    tag = release["tag_name"]
    if not re.fullmatch(r"v[\w.-]+", tag, re.ASCII):
        raise ValueError(f"Unsupported release tag: {tag!r}")

    shutil.copytree(SITE / "media", output / "media")
    images = ROOT / "HMCL/src/main/resources/assets/img"
    shutil.copyfile(images / "icon@4x.png", output / "media/icon.png")
    shutil.copyfile(images / "wallpapers/2016-02-25.jpg", output / "media/dusk.jpg")
    shutil.copyfile(ROOT / "LICENSE", output / "license.txt")
    shutil.copyfile(SITE / "style.css", output / "style.css")
    shutil.copyfile(SITE / "_headers", output / "_headers")
    (output / "404.html").write_text(
        '<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">'
        '<meta name="viewport" content="width=device-width, initial-scale=1">'
        "<title>页面不存在 · neoHMCL</title><style>"
        "html{color-scheme:light}body{margin:0;min-height:100vh;display:grid;place-items:center;"
        "background:#0d3a33;color:#f3f0e3;font:16px/1.75 'PingFang SC','Microsoft YaHei',sans-serif}"
        "main{width:min(560px,calc(100% - 48px));padding:64px 0}"
        ".code{margin:0;color:#d9ff8a;font:600 14px/1 'Cascadia Mono',Consolas,monospace;letter-spacing:.2em}"
        "h1{margin:18px 0 12px;font-size:clamp(40px,9vw,64px);line-height:1.05;letter-spacing:-.04em}"
        "p{margin:0 0 28px;color:#b9cec3}"
        "a{display:inline-block;padding:14px 22px;background:#d9ff8a;color:#082823;font-weight:700;text-decoration:none}"
        "a:hover{background:#e7ffb2}</style></head><body><main>"
        '<p class="code">404</p><h1>页面不存在</h1>'
        '<p>这个地址没有内容，回到首页下载当前版本。</p>'
        '<a href="/">返回 neoHMCL 首页</a></main></body></html>',
        encoding="utf-8",
    )

    download_dir = output / "downloads" / tag
    download_dir.mkdir(parents=True)
    values = {"version": tag, "release_url": release["html_url"], "source_url": f"https://github.com/{REPO}/tree/{tag}"}
    packages = []
    for label, prefix, extension in PACKAGES:
        asset, = [item for item in release["assets"] if item["name"].startswith(prefix) and item["name"].endswith(f".{extension}")]
        if asset["size"] > 25 * 1024 * 1024:
            raise ValueError(f"{asset['name']} exceeds the Pages file limit")
        filename = f"neoHMCL-{tag}.{extension}"
        path = download_dir / filename
        packages.append((label, extension, asset, path))
    with ThreadPoolExecutor(max_workers=len(packages)) as pool:
        digests = [pool.submit(download, asset, path) for _, _, asset, path in packages]
    links, checksums = [], []
    for (label, extension, _, path), task in zip(packages, digests):
        digest = task.result()
        url = path.relative_to(output).as_posix()
        checksums.append(f"{digest}  {url}")
        size = f"{path.stat().st_size / (1024 * 1024):.1f}"
        if extension == "exe":
            values.update(exe_path=url, exe_size=size)
        badge = '<span class="tag">推荐</span>' if extension == "exe" else ""
        links.append(
            f'          <li><a class="pkg" href="{url}" download>'
            f'<span class="pkg-name">{label}{badge}</span>'
            f'<span class="pkg-meta">.{extension} · {size} MiB</span>'
            f'<span class="pkg-go" aria-hidden="true">↓</span></a></li>'
        )
    page = (SITE / "index.html").read_text(encoding="utf-8")
    for key, value in values.items():
        page = page.replace("{{" + key + "}}", html.escape(value, quote=True))
    (output / "index.html").write_text(page.replace("{{files}}", "\n".join(links)), encoding="utf-8")
    (output / "checksums.txt").write_text("\n".join(checksums) + "\n", encoding="ascii")
    print(f"Built {tag} with {len(links)} verified packages.")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(dir=SITE) as temp:
        staging = Path(temp) / "public"
        build(staging)
        public = SITE / "dist"
        if public.exists():
            public.rename(Path(temp) / "previous")
        staging.rename(public)
