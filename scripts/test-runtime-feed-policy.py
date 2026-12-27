#!/usr/bin/env python3
from __future__ import annotations

import hashlib
import importlib.util
import json
import pathlib
import tempfile
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("prf", ROOT / "scripts" / "prepare-runtime-feed.py")
prf = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(prf)

KOTLIN = (ROOT / "app/src/main/java/dev/pocketpc/core/update/PocketPcRuntimeBundle.kt").read_text()
WORKFLOW = (ROOT / ".github/workflows/publish-runtime-packages.yml").read_text()
TRUST = (ROOT / "app/src/main/java/dev/pocketpc/core/runtime/GuestToolTrustPolicy.kt").read_text()


def make_inputs(base: pathlib.Path, wine_version: str = "11.0", rootfs_sha: str | None = None,
                inner_differs: bool = False) -> tuple[pathlib.Path, pathlib.Path, pathlib.Path]:
    rootfs = base / "rootfs"
    rootfs.mkdir()
    archive = rootfs / "rootfs.tar.gz"
    archive.write_bytes(b"fake rootfs")
    sha = rootfs_sha or hashlib.sha256(b"fake rootfs").hexdigest()
    (rootfs / "runtime-manifest.json").write_text(json.dumps({
        "schemaVersion": 2, "id": "ubuntu-base-noble-arm64", "version": "24.04.4",
        "architecture": "aarch64", "rootfsSha256": sha,
    }))
    dirs = []
    for tool, version in (("box64", "0.4.4"), ("wine", wine_version)):
        d = base / tool
        (d / "guest-package").mkdir(parents=True)
        manifest = {"schemaVersion": 1, "id": tool, "version": version,
                    "files": [{"path": f"lib/{i:06d}.so", "sha256": "0" * 64} for i in range(4000)]}
        (d / "guest-package" / "guest-tool-manifest.json").write_text(json.dumps(manifest))
        inner = dict(manifest, extra=1) if inner_differs and tool == "wine" else manifest
        with zipfile.ZipFile(d / "guest-package.zip", "w") as z:
            z.writestr("guest-tool-manifest.json", json.dumps(inner))
            z.writestr(f"bin/{tool}", b"x")
        dirs.append(d)
    return rootfs, dirs[0], dirs[1]


def expect_error(code_prefix: str, **kwargs) -> None:
    with tempfile.TemporaryDirectory() as tmp:
        base = pathlib.Path(tmp)
        r, b, w = make_inputs(base, **kwargs)
        try:
            prf.build(r, b, w, "runtime-home-test-1", base / "out", {})
        except prf.FeedError as error:
            assert str(error).startswith(code_prefix), error
            return
    raise AssertionError(f"expected {code_prefix}")


def main() -> None:
    # Script constants must match the app parser and trust policy.
    assert f'"{prf.ASSET_PREFIX}"' in KOTLIN.replace("\n", "").replace(" ", "") or prf.ASSET_PREFIX in KOTLIN
    assert 'listOf("box64", "wine")' in KOTLIN
    assert 'version = "0.4.4"' in TRUST and 'version = "11.0"' in TRUST
    assert "Rogeriomatador/PocketPC-Updates/main/runtime/latest.json" in KOTLIN
    tool_manager = (ROOT / "app/src/main/java/dev/pocketpc/core/runtime/GuestToolPackageManager.kt").read_text()
    runtime_manager = (ROOT / "app/src/main/java/dev/pocketpc/core/runtime/RuntimePackageManager.kt").read_text()
    assert "16L * 1024L * 1024L" in tool_manager and prf.MAX_TOOL_MANIFEST_BYTES == 16 * 1024 * 1024
    assert "MAX_MANIFEST_BYTES = 128 * 1024" in runtime_manager and prf.MAX_MANIFEST_BYTES == 128 * 1024

    with tempfile.TemporaryDirectory() as tmp:
        base = pathlib.Path(tmp)
        r, b, w = make_inputs(base)
        feed = prf.build(r, b, w, "runtime-home-test-1", base / "out", {"wine": "1"})
        assert feed["schemaVersion"] == 1 and feed["published"] is True
        assert feed["packageName"] == "dev.pocketpc.core"
        assert [t["id"] for t in feed["tools"]] == ["box64", "wine"]
        for entry in [feed["rootfs"]["manifest"], feed["rootfs"]["archive"], *feed["tools"]]:
            assert entry["url"].startswith(prf.ASSET_PREFIX + "runtime-home-test-1/")
            assert "?" not in entry["url"] and ".." not in entry["url"]
            name = entry["url"].rsplit("/", 1)[1]
            assert hashlib.sha256((base / "out/assets" / name).read_bytes()).hexdigest() == entry["sha256"]
        on_disk = json.loads((base / "out/latest.json").read_text())
        assert on_disk == feed

    expect_error("RUNTIME_FEED_TOOL_VERSION_NOT_PINNED", wine_version="10.0")
    expect_error("RUNTIME_FEED_ROOTFS_SHA_MISMATCH", rootfs_sha="0" * 64)
    expect_error("RUNTIME_FEED_TOOL_MANIFEST_MISMATCH", inner_differs=True)

    # Publishing stays manual, owner-triggered and never runs on push or PR.
    head = WORKFLOW.split("jobs:", 1)[0]
    assert "workflow_dispatch:" in head
    for trigger in ("pull_request", "schedule:", "workflow_run:"):
        assert trigger not in head, trigger
    if "push:" in head:
        paths = head.split("paths:", 1)[1].split("workflow_dispatch:", 1)[0]
        listed = [line.strip()[2:] for line in paths.splitlines() if line.strip().startswith("- ")]
        assert listed == [".github/home-test-runtime.trigger"], listed
    assert "confirm_owner_yes" in WORKFLOW
    assert "prepare-runtime-feed.py" in WORKFLOW
    assert "--prerelease" in WORKFLOW
    assert "runtime/latest.json" in WORKFLOW
    print("RUNTIME_FEED_POLICY_OK")


if __name__ == "__main__":
    main()
