#!/usr/bin/env python3
"""Policy tests for the owner-approved Home Test PRoot substrate."""

from __future__ import annotations

import hashlib
import importlib.util
import json
import shutil
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def load(name: str):
    spec = importlib.util.spec_from_file_location(name.replace("-", "_"), ROOT / "scripts" / name)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


approval_mod = load("make-proot-home-test-approval.py")
verify_mod = load("verify-proot-home-test-apk.py")

FILES = {
    "proot": ("libproot.so", True),
    "loader64": ("libproot_loader.so", True),
    "libandroid-shmem": ("libandroid-shmem.so", False),
    "libtalloc": ("libtalloc.so", False),
}


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def fake_bundle(root: Path, **overrides) -> Path:
    bundle = root / "bundle"
    jni = bundle / "jniLibs/arm64-v8a"
    jni.mkdir(parents=True)
    artifacts = []
    for role, (name, executable) in FILES.items():
        payload = ("payload-" + role).encode()
        (jni / name).write_bytes(payload)
        artifacts.append({
            "role": role,
            "fileName": name,
            "bytes": len(payload),
            "sha256": sha(payload),
            "executableRequired": executable,
        })
    manifest = {
        "schemaVersion": 1,
        "status": "DEVICE_VALIDATION_CANDIDATE",
        "productionApproved": False,
        "sourceLockSha256": sha(approval_mod.LOCK.read_bytes()),
        "artifactContractSha256": sha(approval_mod.CONTRACT.read_bytes()),
        "artifacts": artifacts,
        "review": {
            "sourceAudit": True,
            "elfAudit": True,
            "licenseAudit": True,
            "packagingAudit": True,
            "deviceAudit": False,
        },
    }
    for key, value in overrides.items():
        if key == "review":
            manifest["review"].update(value)
        else:
            manifest[key] = value
    (bundle / "assets").mkdir(parents=True)
    (bundle / "assets/proot-device-validation.json").write_text(json.dumps(manifest), encoding="utf-8")
    return bundle


def expect_refused(fn, marker: str, failures: list[str]) -> None:
    try:
        fn()
    except SystemExit as error:
        if marker not in str(error):
            failures.append(f"expected {marker}, got {error}")
        return
    failures.append("expected refusal " + marker)


def fake_apk(path: Path, bundle: Path, *, approval_override: bytes | None = None) -> None:
    with zipfile.ZipFile(path, "w") as archive:
        archive.writestr("assets/proot/LOCK.json", approval_mod.LOCK.read_bytes())
        archive.writestr("assets/proot/ARTIFACT_CONTRACT.json", approval_mod.CONTRACT.read_bytes())
        archive.writestr(
            "assets/proot/ARTIFACTS.lock.json",
            (bundle / "assets/proot/ARTIFACTS.lock.json").read_bytes(),
        )
        archive.writestr(
            "assets/proot-substrate-approval.json",
            approval_override
            if approval_override is not None
            else (bundle / "assets/proot-substrate-approval.json").read_bytes(),
        )
        for name, _ in FILES.values():
            archive.writestr("lib/arm64-v8a/" + name, (bundle / "jniLibs/arm64-v8a" / name).read_bytes())


def main() -> int:
    failures: list[str] = []

    embedded = json.loads((ROOT / "app/src/main/assets/proot-substrate-approval.json").read_text(encoding="utf-8"))
    if embedded.get("status") != "NOT_APPROVED" or embedded.get("approved") is not False:
        failures.append("repository approval must stay NOT_APPROVED; Home Test approval is build-time only")
    if (ROOT / "third_party/proot/ARTIFACTS.lock.json").exists():
        failures.append("ARTIFACTS.lock.json must not be committed; it is generated per Home Test build")

    model = (ROOT / "app/src/main/java/dev/pocketpc/core/runtime/SubstrateApprovalModel.kt").read_text(encoding="utf-8")
    for needle in ('HOME_TEST_STATUS = "APPROVED_HOME_TEST"', "não pode declarar deviceAudit concluído", '"deviceAudit obrigatório."'):
        if needle not in model:
            failures.append("validator missing: " + needle)

    workflow = (ROOT / ".github/workflows/publish-home-test-update.yml").read_text(encoding="utf-8")
    for needle in (
        "scripts/make-proot-home-test-approval.py",
        '-Ppocketpc.prootValidationCandidateDir="$RUNNER_TEMP/pocketpc-proot-bundle"',
        "scripts/verify-proot-home-test-apk.py",
        "scripts/audit-proot-source-licenses.py",
    ):
        if needle not in workflow:
            failures.append("Home Test OTA workflow missing: " + needle)

    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        bundle = fake_bundle(root)
        approval = approval_mod.build(bundle, "test approval")
        if approval["status"] != "APPROVED_HOME_TEST" or approval["review"]["deviceAudit"] is not False:
            failures.append("approval must be APPROVED_HOME_TEST with deviceAudit=false")
        if approval["artifactLockSha256"] != sha((bundle / "assets/proot/ARTIFACTS.lock.json").read_bytes()):
            failures.append("artifact lock digest mismatch")
        if [a["role"] for a in approval["artifacts"]] != list(FILES):
            failures.append("artifact roles out of order or incomplete")

        apk = root / "ok.apk"
        fake_apk(apk, bundle)
        verify_mod.verify(apk, bundle)

        bad = root / "notoverlaid.apk"
        fake_apk(bad, bundle, approval_override=(ROOT / "app/src/main/assets/proot-substrate-approval.json").read_bytes())
        expect_refused(lambda: verify_mod.verify(bad, bundle), "APPROVAL_NOT_OVERLAID", failures)

    with tempfile.TemporaryDirectory() as tmp:
        bundle = fake_bundle(Path(tmp), review={"licenseAudit": False})
        expect_refused(lambda: approval_mod.build(bundle, "x"), "AUDIT_MISSING:licenseAudit", failures)

    with tempfile.TemporaryDirectory() as tmp:
        bundle = fake_bundle(Path(tmp))
        (bundle / "jniLibs/arm64-v8a/libproot.so").write_bytes(b"tampered")
        expect_refused(lambda: approval_mod.build(bundle, "x"), "ARTIFACT_MISMATCH:proot", failures)

    with tempfile.TemporaryDirectory() as tmp:
        bundle = fake_bundle(Path(tmp), sourceLockSha256="0" * 64)
        expect_refused(lambda: approval_mod.build(bundle, "x"), "SOURCE_LOCK_MISMATCH", failures)

    expect_refused(lambda: approval_mod.build(ROOT / "app", "x"), "INSIDE_REPOSITORY", failures)

    if failures:
        for failure in failures:
            print("FAIL:", failure)
        return 1
    print("PROOT_HOME_TEST_APPROVAL_POLICY_OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
