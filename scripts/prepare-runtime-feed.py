#!/usr/bin/env python3
"""Stage the Home Test PC runtime (Ubuntu rootfs, Box64, Wine) for publication.

Reads the review artifacts produced by rootfs-arm64-package.yml,
box64-aarch64-build.yml and wine-x86_64-build.yml, checks every digest and
identity against the app's pins, copies the files under fixed release asset
names and writes runtime/latest.json in the schema parsed by
PocketPcRuntimeBundle.kt. It publishes nothing by itself.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import pathlib
import re
import shutil
import sys
import zipfile

PACKAGE_NAME = "dev.pocketpc.core"
ASSET_PREFIX = "https://github.com/Rogeriomatador/PocketPC-Updates/releases/download/"
TOOL_PINS = {"box64": "0.4.4", "wine": "11.0"}
TOOL_ORDER = ["box64", "wine"]
SAFE_NAME = re.compile(r"^[A-Za-z0-9._+-]{1,128}$")
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
MAX_MANIFEST_BYTES = 128 * 1024  # RuntimePackageManager limit
MAX_TOOL_MANIFEST_BYTES = 16 * 1024 * 1024  # GuestToolPackageManager limit
MAX_ARCHIVE_BYTES = 2 * 1024 * 1024 * 1024
ROOTFS_ARCHES = {"arm64", "aarch64", "arm64-v8a"}


class FeedError(RuntimeError):
    pass


def sha256_file(path: pathlib.Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def require(condition: bool, code: str) -> None:
    if not condition:
        raise FeedError(code)


def find_one(directory: pathlib.Path, name: str) -> pathlib.Path:
    matches = sorted(p for p in directory.rglob(name) if p.is_file())
    require(len(matches) == 1, f"RUNTIME_FEED_EXPECTED_ONE:{directory.name}/{name}:{len(matches)}")
    return matches[0]


def load_json(path: pathlib.Path, limit: int) -> dict:
    require(path.stat().st_size <= limit, f"RUNTIME_FEED_JSON_TOO_LARGE:{path.name}")
    value = json.loads(path.read_text(encoding="utf-8"))
    require(isinstance(value, dict), f"RUNTIME_FEED_JSON_NOT_OBJECT:{path.name}")
    return value


def file_entry(path: pathlib.Path, tag: str, asset: str, limit: int) -> dict:
    size = path.stat().st_size
    require(0 < size <= limit, f"RUNTIME_FEED_SIZE_INVALID:{asset}")
    return {"url": f"{ASSET_PREFIX}{tag}/{asset}", "sha256": sha256_file(path), "bytes": size}


def check_tool(directory: pathlib.Path, tool_id: str) -> tuple[pathlib.Path, dict]:
    package = find_one(directory, "guest-package.zip")
    outer = load_json(find_one(directory, "guest-tool-manifest.json"), MAX_TOOL_MANIFEST_BYTES)
    with zipfile.ZipFile(package) as archive:
        names = archive.namelist()
        require(
            all(not n.startswith("/") and ".." not in pathlib.PurePosixPath(n).parts for n in names),
            f"RUNTIME_FEED_ZIP_UNSAFE_PATH:{tool_id}",
        )
        inner_names = [n for n in names if pathlib.PurePosixPath(n).name == "guest-tool-manifest.json"]
        require(len(inner_names) == 1, f"RUNTIME_FEED_ZIP_MANIFEST_COUNT:{tool_id}:{len(inner_names)}")
        inner = json.loads(archive.read(inner_names[0]).decode("utf-8"))
    require(inner == outer, f"RUNTIME_FEED_TOOL_MANIFEST_MISMATCH:{tool_id}")
    require(outer.get("id") == tool_id, f"RUNTIME_FEED_TOOL_ID_MISMATCH:{tool_id}:{outer.get('id')}")
    require(
        outer.get("version") == TOOL_PINS[tool_id],
        f"RUNTIME_FEED_TOOL_VERSION_NOT_PINNED:{tool_id}:{outer.get('version')}",
    )
    return package, outer


def build(rootfs_dir: pathlib.Path, box64_dir: pathlib.Path, wine_dir: pathlib.Path,
          tag: str, out_dir: pathlib.Path, source_runs: dict[str, str]) -> dict:
    require(SAFE_NAME.fullmatch(tag) is not None, "RUNTIME_FEED_TAG_INVALID")
    require(not out_dir.exists() or not any(out_dir.iterdir()), "RUNTIME_FEED_OUT_NOT_EMPTY")
    assets = out_dir / "assets"
    assets.mkdir(parents=True, exist_ok=True)

    archive = find_one(rootfs_dir, "rootfs.tar.gz")
    manifest_path = find_one(rootfs_dir, "runtime-manifest.json")
    manifest = load_json(manifest_path, MAX_MANIFEST_BYTES)
    rootfs_id = str(manifest.get("id", ""))
    rootfs_version = str(manifest.get("version", ""))
    require(SAFE_NAME.fullmatch(rootfs_id) is not None, "RUNTIME_FEED_ROOTFS_ID_INVALID")
    require(SAFE_NAME.fullmatch(rootfs_version) is not None, "RUNTIME_FEED_ROOTFS_VERSION_INVALID")
    require(str(manifest.get("architecture", "")).lower() in ROOTFS_ARCHES, "RUNTIME_FEED_ROOTFS_ARCH")
    declared = str(manifest.get("rootfsSha256", "")).lower()
    require(SHA256_RE.fullmatch(declared) is not None, "RUNTIME_FEED_ROOTFS_SHA_MISSING")
    require(declared == sha256_file(archive), "RUNTIME_FEED_ROOTFS_SHA_MISMATCH")

    names = {
        "manifest": "runtime-manifest.json",
        "archive": "rootfs-ubuntu-arm64.tar.gz",
    }
    shutil.copyfile(manifest_path, assets / names["manifest"])
    shutil.copyfile(archive, assets / names["archive"])

    tools = []
    for tool_id, directory in zip(TOOL_ORDER, (box64_dir, wine_dir)):
        package, tool_manifest = check_tool(directory, tool_id)
        asset = f"{tool_id}-{tool_manifest['version']}-guest-package.zip"
        shutil.copyfile(package, assets / asset)
        tools.append({"id": tool_id, "version": tool_manifest["version"],
                      **file_entry(assets / asset, tag, asset, MAX_ARCHIVE_BYTES)})

    feed = {
        "schemaVersion": 1,
        "packageName": PACKAGE_NAME,
        "published": True,
        "channel": "home-test",
        "releaseTag": tag,
        "rootfs": {
            "id": rootfs_id,
            "version": rootfs_version,
            "manifest": file_entry(assets / names["manifest"], tag, names["manifest"], MAX_MANIFEST_BYTES),
            "archive": file_entry(assets / names["archive"], tag, names["archive"], MAX_ARCHIVE_BYTES),
        },
        "tools": tools,
        "sourceRuns": dict(sorted(source_runs.items())),
        "evidence": "TEST: digests and pins checked in CI; device install is PHYSICAL and still pending.",
    }
    (out_dir / "latest.json").write_text(json.dumps(feed, indent=2, sort_keys=False) + "\n", encoding="utf-8")
    return feed


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rootfs-dir", type=pathlib.Path, required=True)
    parser.add_argument("--box64-dir", type=pathlib.Path, required=True)
    parser.add_argument("--wine-dir", type=pathlib.Path, required=True)
    parser.add_argument("--tag", required=True)
    parser.add_argument("--out-dir", type=pathlib.Path, required=True)
    parser.add_argument("--source-run", action="append", default=[], help="name=run_id")
    args = parser.parse_args(argv)
    runs = {}
    for item in args.source_run:
        key, _, value = item.partition("=")
        require(key in {"rootfs", "box64", "wine"} and value.isdigit(), "RUNTIME_FEED_SOURCE_RUN_INVALID")
        runs[key] = value
    try:
        feed = build(args.rootfs_dir, args.box64_dir, args.wine_dir, args.tag, args.out_dir, runs)
    except FeedError as error:
        print(str(error), file=sys.stderr)
        return 1
    total = feed["rootfs"]["manifest"]["bytes"] + feed["rootfs"]["archive"]["bytes"] + sum(t["bytes"] for t in feed["tools"])
    print(f"RUNTIME_FEED_STAGED tag={feed['releaseTag']} bytes={total}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
