"""Portable pyOCD wrapper for the known BG22 board; never auto-unlock."""

import argparse
from pathlib import Path
import subprocess
import sys


def run(arguments):
    result = subprocess.run([sys.executable, "-m", "pyocd", *arguments], check=False)
    if result.returncode:
        raise SystemExit(result.returncode)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--uid", required=True)
    parser.add_argument("--target", default="efr32bg22c224f512gm32")
    parser.add_argument("--frequency", type=int, default=5000)
    commands = parser.add_subparsers(dest="action", required=True)
    for action in ("dp", "core", "identity", "blank", "reset"):
        commands.add_parser(action)
    flash = commands.add_parser("flash")
    flash.add_argument("--firmware", type=Path, required=True)
    args = parser.parse_args()
    common = ["-t", args.target, "--uid", args.uid, "-f", str(args.frequency),
              "-O", "auto_unlock=false", "-O", "scan_all_aps=false",
              "-O", "adi.v5.max_invalid_ap_count=0"]
    if args.action == "dp":
        run(["commander", *common, "-H", "-N", "-c", "initdp",
             "-c", "readdp 0x0", "-c", "exit"])
    elif args.action == "reset":
        run(["reset", *common])
    elif args.action == "flash":
        firmware = args.firmware.resolve(strict=True)
        suffix = firmware.suffix.lower()
        formats = {".bin": "bin", ".hex": "hex", ".elf": "elf", ".out": "elf"}
        if suffix not in formats or not firmware.is_file():
            parser.error("Firmware must be a .bin, .hex, .elf or .out file")
        extra = ["--format", formats[suffix]]
        if suffix == ".bin":
            extra += ["-a", "0x0"]
        run(["load", *common, "-M", "halt", *extra, str(firmware)])
        run(["reset", *common])
    else:
        lines = {
            "core": ["halt", "read32 0xE000ED00", "reg pc", "reg sp"],
            "identity": ["halt", "read32 0x0FE08040", "read32 0x0FE08044"],
            "blank": ["halt", "read32 0x00000000 16"],
        }[args.action]
        if args.action == "identity":
            print("EUI48L and EUI48H follow. Example: 5274b087 / ffff08fd -> 08:FD:52:74:B0:87.", flush=True)
        if args.action == "blank":
            print("Inspect all four words below for ffffffff. This checks only the first 16 bytes.", flush=True)
        options = [item for line in lines + ["reset", "exit"] for item in ("-c", line)]
        run(["commander", *common, "-M", "halt", *options])


if __name__ == "__main__":
    main()
