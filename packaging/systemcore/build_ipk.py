#!/usr/bin/env python3
"""Build a SystemCore .ipk from control/ + overlay/, stuffing in a fat JAR."""

from __future__ import annotations

import argparse
import io
import shutil
import tarfile
import time
from pathlib import Path


def ar_member(name: str, data: bytes) -> bytes:
    header = (
        f"{name:<16}{0:<12}{0:<6}{0:<6}{0o100644:<8}{len(data):<10}`\n"
    ).encode("ascii")
    out = header + data
    if len(data) % 2 == 1:
        out += b"\n"
    return out


def tar_bytes(root: Path, arcname_prefix: str = ".") -> bytes:
    buf = io.BytesIO()
    mtime = int(time.time())
    with tarfile.open(fileobj=buf, mode="w:gz", format=tarfile.GNU_FORMAT) as tar:
        for path in sorted(root.rglob("*")):
            if not path.is_file():
                continue
            rel = path.relative_to(root).as_posix()
            info = tar.gettarinfo(path, arcname=f"{arcname_prefix}/{rel}")
            info.uid = 0
            info.gid = 0
            info.uname = "root"
            info.gname = "root"
            info.mtime = mtime
            if path.suffix in {".sh", ""} or path.name in {
                "postinst",
                "prerm",
                "postrm",
                "photonvision.sh",
            }:
                info.mode = 0o755
            else:
                info.mode = 0o644
            with path.open("rb") as fh:
                tar.addfile(info, fh)
    return buf.getvalue()


def penguin_version(repo_root: Path) -> str:
    """The PenguinPV version without the leading v, e.g. 2027.0.0-alpha-7-penguin.1."""
    props = {}
    for line in (repo_root / "penguin.properties").read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            props[key.strip()] = value.strip()
    return f"{props['penguinWpilibVersion']}-penguin.{props['penguinBuild']}"


def read_control_field(control: Path, field: str) -> str:
    prefix = f"{field}:"
    for line in control.read_text(encoding="utf-8").splitlines():
        if line.startswith(prefix):
            return line[len(prefix) :].strip()
    raise SystemExit(f"Missing {field} in {control}")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--jar", required=True, type=Path, help="linuxarm64 PhotonVision fat JAR")
    parser.add_argument("--out-dir", type=Path, default=None)
    parser.add_argument(
        "--version",
        default=None,
        help="Package version. Defaults to the PenguinPV version from penguin.properties.",
    )
    args = parser.parse_args()

    here = Path(__file__).resolve().parent
    control_dir = here / "control"
    overlay = here / "overlay"
    jar = args.jar.resolve()
    if not jar.is_file():
        raise SystemExit(f"JAR not found: {jar}")

    name = read_control_field(control_dir / "control", "Package")
    version = args.version or penguin_version(here.parent.parent)
    out_dir = args.out_dir or here
    out_dir.mkdir(parents=True, exist_ok=True)
    ipk_path = out_dir / f"{name}_{version}.ipk"

    staging = here / "build" / f"{name}_{version}"
    if staging.exists():
        shutil.rmtree(staging)
    shutil.copytree(overlay, staging, dirs_exist_ok=True)
    dest_jar = staging / "opt" / "photonvision-napa" / "photonvision.jar"
    dest_jar.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(jar, dest_jar)

    control_staging = here / "build" / "CONTROL"
    if control_staging.exists():
        shutil.rmtree(control_staging)
    shutil.copytree(control_dir, control_staging)
    control_file = control_staging / "control"
    control_file.write_text(
        "".join(
            f"Version: {version}\n" if line.startswith("Version:") else line
            for line in control_file.read_text(encoding="utf-8").splitlines(keepends=True)
        ),
        encoding="utf-8",
        newline="\n",
    )

    data_tar = tar_bytes(staging)
    control_tar = tar_bytes(control_staging, arcname_prefix=".")

    ipk = b"!<arch>\n" + ar_member("control.tar.gz", control_tar) + ar_member("data.tar.gz", data_tar)
    ipk_path.write_bytes(ipk)

    shutil.rmtree(here / "build", ignore_errors=True)
    print(f"Wrote {ipk_path} ({ipk_path.stat().st_size / 1_000_000:.1f} MB)")


if __name__ == "__main__":
    main()
